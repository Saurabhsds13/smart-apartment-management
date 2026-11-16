package com.societix.facilitybooking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.LocalTime;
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
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindowInput;
import com.societix.facilitybooking.api.FacilityInput;
import com.societix.facilitybooking.api.FacilityView;
import com.societix.identity.api.MembershipRole;

@DisplayName("FacilityServiceImpl (task 29.1; Req 12.1, RD7)")
class FacilityServiceImplTest {

    @Nested
    @DisplayName("configure")
    class Configure {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER"})
        @DisplayName("a configurer creates an active facility under the owning society, audited")
        void create(MembershipRole role) {
            FacilityFixture fx = new FacilityFixture(role);

            FacilityView v = fx.service.create(new FacilityInput("  Clubhouse  ", ApprovalPolicy.STAFF_APPROVAL, 50,
                    FacilityFixture.window()));

            assertThat(v.name()).isEqualTo("Clubhouse");
            assertThat(v.approvalPolicy()).isEqualTo(ApprovalPolicy.STAFF_APPROVAL);
            assertThat(v.capacity()).isEqualTo(50);
            assertThat(v.active()).isTrue();
            assertThat(v.bookableWindow().openTime()).isEqualTo(LocalTime.of(6, 0));
            assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(FacilityFixture.SOCIETY_A);
            assertThat(fx.store.get(v.id()).getBookableWindow()).contains("\"openTime\":\"06:00\"");
            ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(entry.capture());
            assertThat(entry.getValue().action()).isEqualTo("FACILITY_CREATED");
            assertThat(entry.getValue().societyId()).isEqualTo(FacilityFixture.SOCIETY_A);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT", "FAMILY_MEMBER",
                "ACCOUNTANT", "SECURITY_GUARD", "AUDITOR", "MAINTENANCE_STAFF"})
        @DisplayName("other roles cannot create or update; nothing changes or is audited (Req 3.3)")
        void denied(MembershipRole role) {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            UUID id = fx.service.create(FacilityFixture.input("Hall")).id();
            fx.actingAs(role);

            assertThatThrownBy(() -> fx.service.create(FacilityFixture.input("Gym")))
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.update(id, FacilityFixture.input("Renamed"), true))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(fx.store).hasSize(1);
            assertThat(fx.store.get(id).getName()).isEqualTo("Hall");
            verify(fx.audit, times(1)).record(any());
        }

        @Test
        @DisplayName("names are unique per society case-insensitively, but may repeat across societies")
        void duplicateName() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            fx.seedForeign("Clubhouse");
            fx.service.create(FacilityFixture.input("Clubhouse"));

            assertThatThrownBy(() -> fx.service.create(FacilityFixture.input("CLUBHOUSE")))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactly("name"));
            assertThat(fx.store).hasSize(2);
        }

        @Test
        @DisplayName("invalid settings report every offending field and create nothing")
        void invalid() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.FACILITY_MANAGER);
            FacilityInput bad = new FacilityInput(" ", null, 0,
                    new BookableWindowInput("22:00", "06:00", 30, 30, 240, 30));

            assertThatThrownBy(() -> fx.service.create(bad))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactlyInAnyOrder(
                            "name", "approvalPolicy", "capacity", "bookableWindow.closeTime"));
            assertThat(fx.store).isEmpty();
            verify(fx.audit, never()).record(any());
        }

        @Test
        @DisplayName("a missing bookable window or capacity is rejected")
        void missing() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            assertThatThrownBy(() -> fx.service.create(new FacilityInput("Hall", ApprovalPolicy.AUTO, null, null)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactlyInAnyOrder("capacity", "bookableWindow"));
        }

        @Test
        @DisplayName("update replaces the configuration; deactivate and reactivate are audited distinctly")
        void updateAndDeactivate() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            UUID id = fx.service.create(FacilityFixture.input("Hall")).id();

            FacilityView updated = fx.service.update(id, new FacilityInput("Party Hall", ApprovalPolicy.STAFF_APPROVAL,
                    80, new BookableWindowInput("08:00", "24:00", 60, 60, 480, 60)), true);
            assertThat(updated.name()).isEqualTo("Party Hall");
            assertThat(updated.bookableWindow().closesAtMidnight()).isTrue();
            assertThat(updated.bookableWindow().maxAdvanceDays()).isEqualTo(60);

            FacilityInput same = new FacilityInput("Party Hall", ApprovalPolicy.STAFF_APPROVAL, 80,
                    new BookableWindowInput("08:00", "00:00", 60, 60, 480, 60));
            assertThat(fx.service.update(id, same, false).active()).isFalse();
            assertThat(fx.service.update(id, same, true).active()).isTrue();

            ArgumentCaptor<AuditEntry> entries = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit, times(4)).record(entries.capture());
            assertThat(entries.getAllValues()).extracting(AuditEntry::action).containsExactly(
                    "FACILITY_CREATED", "FACILITY_UPDATED", "FACILITY_DEACTIVATED", "FACILITY_REACTIVATED");
        }

        @Test
        @DisplayName("an update with no change writes nothing and is not audited")
        void noop() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            UUID id = fx.service.create(FacilityFixture.input("Hall")).id();
            fx.service.update(id, FacilityFixture.input("Hall"), true);
            verify(fx.audit, times(1)).record(any());
        }

        @Test
        @DisplayName("renaming onto another facility's name is rejected; keeping one's own name is fine")
        void renameDuplicate() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            fx.service.create(FacilityFixture.input("Gym"));
            UUID id = fx.service.create(FacilityFixture.input("Hall")).id();

            assertThatThrownBy(() -> fx.service.update(id, FacilityFixture.input("gym"), true))
                    .isInstanceOf(ValidationException.class);
            assertThat(fx.service.update(id, new FacilityInput("HALL", ApprovalPolicy.AUTO, 20,
                    FacilityFixture.window()), true).name()).isEqualTo("HALL");
        }

        @Test
        @DisplayName("another society's facility is not-found for update (Req 1.7)")
        void foreignUpdate() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            Facility foreign = fx.seedForeign("Pool");

            assertThatThrownBy(() -> fx.service.update(foreign.getId(), FacilityFixture.input("Mine"), true))
                    .isInstanceOf(NotFoundException.class);
            assertThat(fx.store.get(foreign.getId()).getName()).isEqualTo("Pool");
            verify(fx.audit, never()).record(any());
        }
    }

    @Nested
    @DisplayName("browse")
    class Browse {

        @Test
        @DisplayName("residents see active facilities only; configurers also see inactive ones")
        void visibility() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            fx.service.create(FacilityFixture.input("Clubhouse"));
            UUID gym = fx.service.create(FacilityFixture.input("Gym")).id();
            fx.service.update(gym, FacilityFixture.input("Gym"), false);
            fx.seedForeign("Pool");

            assertThat(names(fx.service.list(null, false, 0, 20).content())).containsExactly("Clubhouse", "Gym");
            assertThat(names(fx.service.list(null, true, 0, 20).content())).containsExactly("Clubhouse");
            assertThat(fx.service.get(gym).active()).isFalse();

            for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT,
                    MembershipRole.FAMILY_MEMBER, MembershipRole.AUDITOR)) {
                fx.actingAs(role);
                assertThat(names(fx.service.list(null, false, 0, 20).content())).containsExactly("Clubhouse");
                assertThatThrownBy(() -> fx.service.get(gym)).isInstanceOf(NotFoundException.class);
            }
        }

        @Test
        @DisplayName("name search is case-insensitive and tenant-scoped")
        void search() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.FACILITY_MANAGER);
            fx.service.create(FacilityFixture.input("Clubhouse"));
            fx.service.create(FacilityFixture.input("Club Pool"));
            fx.service.create(FacilityFixture.input("Gym"));
            fx.seedForeign("Club B");
            fx.actingAs(MembershipRole.OWNER);

            assertThat(names(fx.service.list("  CLUB ", false, 0, 20).content()))
                    .containsExactly("Club Pool", "Clubhouse");
        }

        @Test
        @DisplayName("another society's facility is not-found (Req 1.7)")
        void foreignGet() {
            FacilityFixture fx = new FacilityFixture(MembershipRole.SOCIETY_ADMIN);
            Facility foreign = fx.seedForeign("Pool");
            assertThatThrownBy(() -> fx.service.get(foreign.getId())).isInstanceOf(NotFoundException.class);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SECURITY_GUARD", "VENDOR"})
        @DisplayName("roles without any facility/booking grant cannot browse")
        void deniedBrowse(MembershipRole role) {
            FacilityFixture fx = new FacilityFixture(role);
            assertThatThrownBy(() -> fx.service.list(null, false, 0, 20))
                    .isInstanceOf(AuthorizationException.class);
        }
    }

    private static List<String> fields(Throwable e) {
        return ((ValidationException) e).getFieldErrors().stream().map(ApiFieldError::field).toList();
    }

    private static List<String> names(List<FacilityView> views) {
        return views.stream().map(FacilityView::name).toList();
    }
}
