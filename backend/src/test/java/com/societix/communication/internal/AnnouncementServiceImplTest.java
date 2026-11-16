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

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.communication.api.AnnouncementView;
import com.societix.identity.api.MembershipRole;

/** Publishing, targeting, fan-out, and scoped listing of announcements (task 19.1; Req 6.1-6.7). */
@DisplayName("AnnouncementServiceImpl")
class AnnouncementServiceImplTest {

    private final AnnouncementFixture fx = new AnnouncementFixture(MembershipRole.SOCIETY_ADMIN);

    // ------------------------------------------------------------------ publish + fan-out

    @Test
    @DisplayName("a society-wide announcement notifies each active resident of the society exactly once (Req 6.3, 6.4)")
    void societyWideFanOut() {
        UUID b1 = fx.building(SOCIETY_A);
        UUID b2 = fx.building(SOCIETY_A);
        UUID f1 = fx.flat(b1);
        UUID f2 = fx.flat(b2);
        UUID alice = fx.resident(f1);
        UUID bob = fx.resident(f2);
        fx.resident(f2, alice); // alice lives in two flats: still one notification
        UUID outsider = fx.resident(fx.flat(fx.building(SOCIETY_B)));

        AnnouncementView v = fx.service.publish("  Water cut  ", "Tomorrow 10-12.", null, null);

        assertThat(v.targetType()).isEqualTo(AnnouncementTargetType.SOCIETY);
        assertThat(v.targetId()).isNull();
        assertThat(v.title()).isEqualTo("Water cut");
        assertThat(fx.store).containsKey(v.id());
        assertThat(fx.recipients()).containsExactlyInAnyOrder(alice, bob).doesNotContain(outsider);
        assertThat(fx.sent).allSatisfy(s -> {
            assertThat(s.societyId()).isEqualTo(SOCIETY_A);
            assertThat(s.payload().type()).isEqualTo(AnnouncementServiceImpl.NOTIFICATION_TYPE);
            assertThat(s.payload().title()).isEqualTo("Water cut");
            assertThat(s.payload().data()).containsEntry("announcementId", v.id().toString());
        });
        verify(fx.audit).record(any(AuditEntry.class));
    }

    @Test
    @DisplayName("a building announcement notifies only residents of that building's flats (Req 6.5)")
    void buildingFanOut() {
        UUID b1 = fx.building(SOCIETY_A);
        UUID b2 = fx.building(SOCIETY_A);
        UUID in1 = fx.resident(fx.flat(b1));
        UUID in2 = fx.resident(fx.flat(b1));
        UUID other = fx.resident(fx.flat(b2));

        fx.service.publish("Lift maintenance", "", AnnouncementTargetType.BUILDING, b1);

        assertThat(fx.recipients()).containsExactlyInAnyOrder(in1, in2).doesNotContain(other);
    }

    @Test
    @DisplayName("a building announcement reaches residents beyond the first page of flats")
    void buildingFanOutAcrossFlatPages() {
        UUID b = fx.building(SOCIETY_A);
        for (int i = 0; i < 150; i++) {
            fx.resident(fx.flat(b));
        }

        fx.service.publish("Census", null, AnnouncementTargetType.BUILDING, b);

        assertThat(fx.recipients()).hasSize(150).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("a flat announcement notifies only that flat's residents (Req 6.5)")
    void flatFanOut() {
        UUID b = fx.building(SOCIETY_A);
        UUID f1 = fx.flat(b);
        UUID owner = fx.resident(f1);
        UUID family = fx.resident(f1);
        UUID neighbour = fx.resident(fx.flat(b));

        AnnouncementView v = fx.service.publish("Parcel at gate", "Collect it.", AnnouncementTargetType.FLAT, f1);

        assertThat(v.targetId()).isEqualTo(f1);
        assertThat(fx.recipients()).containsExactlyInAnyOrder(owner, family).doesNotContain(neighbour);
    }

    @Test
    @DisplayName("an announcement with no targeted residents is still published, with no notifications")
    void noResidents() {
        AnnouncementView v = fx.service.publish("Hello", "", AnnouncementTargetType.SOCIETY, null);

        assertThat(fx.store).containsKey(v.id());
        assertThat(fx.sent).isEmpty();
    }

    @Test
    @DisplayName("the notification carries a bounded preview of a long body; the announcement keeps it all")
    void longBodyPreview() {
        fx.resident(fx.flat(fx.building(SOCIETY_A)));
        String body = "x".repeat(AnnouncementServiceImpl.MAX_BODY);

        AnnouncementView v = fx.service.publish("T".repeat(AnnouncementServiceImpl.MAX_TITLE), body, null, null);

        assertThat(v.body()).hasSize(5000);
        assertThat(fx.sent).singleElement()
                .satisfies(s -> assertThat(s.payload().body()).hasSize(AnnouncementServiceImpl.PREVIEW_LENGTH));
    }

    // ------------------------------------------------------------------ validation (nothing created)

    @Test
    @DisplayName("an empty title, a title over 200, or a body over 5,000 characters is rejected naming the field (Req 6.2)")
    void contentValidation() {
        fx.resident(fx.flat(fx.building(SOCIETY_A)));

        assertRejected(() -> fx.service.publish("   ", "body", null, null), "title");
        assertRejected(() -> fx.service.publish(null, "body", null, null), "title");
        assertRejected(() -> fx.service.publish("t".repeat(201), "body", null, null), "title");
        assertRejected(() -> fx.service.publish("ok", "b".repeat(5001), null, null), "body");
        assertNothingCreated();
    }

    @Test
    @DisplayName("a building or flat that does not exist in the publisher's society is rejected (Req 6.6)")
    void targetValidation() {
        UUID foreignBuilding = fx.building(SOCIETY_B);
        UUID foreignFlat = fx.flat(foreignBuilding);
        fx.resident(foreignFlat);
        fx.resident(fx.flat(fx.building(SOCIETY_A)));

        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.BUILDING, foreignBuilding), "targetId");
        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.FLAT, foreignFlat), "targetId");
        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.BUILDING, UUID.randomUUID()), "targetId");
        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.FLAT, UUID.randomUUID()), "targetId");
        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.FLAT, null), "targetId");
        assertRejected(() -> fx.service.publish("t", "", AnnouncementTargetType.SOCIETY, UUID.randomUUID()), "targetId");
        assertNothingCreated();
    }

    @Test
    @DisplayName("only roles holding ANNOUNCEMENT_PUBLISH may publish; a denial creates nothing")
    void publishRequiresPermission() {
        fx.resident(fx.flat(fx.building(SOCIETY_A)));
        fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());

        assertThatThrownBy(() -> fx.service.publish("t", "", null, null)).isInstanceOf(AuthorizationException.class);
        assertNothingCreated();

        fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());
        fx.service.publish("t", "", null, null);
        assertThat(fx.store).hasSize(1);
    }

    // ------------------------------------------------------------------ listing / visibility

    @Test
    @DisplayName("a resident sees society-wide announcements and those aimed at their building or flat, newest first (Req 6.7)")
    void residentListIsScoped() {
        UUID myBuilding = fx.building(SOCIETY_A);
        UUID otherBuilding = fx.building(SOCIETY_A);
        UUID myFlat = fx.flat(myBuilding);
        UUID neighbourFlat = fx.flat(myBuilding);
        UUID farFlat = fx.flat(otherBuilding);
        UUID me = fx.resident(myFlat);

        UUID all = fx.service.publish("All", "", null, null).id();
        UUID mine = fx.service.publish("Mine", "", AnnouncementTargetType.FLAT, myFlat).id();
        fx.service.publish("Neighbour", "", AnnouncementTargetType.FLAT, neighbourFlat);
        UUID block = fx.service.publish("Block", "", AnnouncementTargetType.BUILDING, myBuilding).id();
        fx.service.publish("Other block", "", AnnouncementTargetType.BUILDING, otherBuilding);
        UUID far = fx.service.publish("Far", "", AnnouncementTargetType.FLAT, farFlat).id();
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);
        UUID foreign = fx.service.publish("Foreign", "", null, null).id();

        fx.actingAs(MembershipRole.OWNER, me);
        List<UUID> seen = fx.service.list(0, 20).content().stream().map(AnnouncementView::id).toList();

        assertThat(seen).containsExactly(block, mine, all);
        assertThat(fx.service.get(mine).title()).isEqualTo("Mine");
        assertThatThrownBy(() -> fx.service.get(far)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fx.service.get(foreign)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("a resident with no active flat sees only society-wide announcements")
    void residentWithoutFlat() {
        UUID f = fx.flat(fx.building(SOCIETY_A));
        UUID all = fx.service.publish("All", "", null, null).id();
        fx.service.publish("Flat", "", AnnouncementTargetType.FLAT, f);

        fx.actingAs(MembershipRole.TENANT_RESIDENT, UUID.randomUUID());

        assertThat(fx.service.list(0, 20).content()).extracting(AnnouncementView::id).containsExactly(all);
    }

    @Test
    @DisplayName("publishers and society-scoped staff see all of their society's announcements, paginated")
    void societyScopedList() {
        UUID f = fx.flat(fx.building(SOCIETY_A));
        fx.service.publish("One", "", null, null);
        fx.service.publish("Two", "", AnnouncementTargetType.FLAT, f);
        fx.service.publish("Three", "", null, null);
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), SOCIETY_B);
        fx.service.publish("Foreign", "", null, null);

        fx.actingAs(MembershipRole.ACCOUNTANT, UUID.randomUUID());
        var first = fx.service.list(0, 2);

        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.content()).extracting(AnnouncementView::title).containsExactly("Three", "Two");
        assertThat(fx.service.list(1, 2).content()).extracting(AnnouncementView::title).containsExactly("One");
    }

    @Test
    @DisplayName("a role without ANNOUNCEMENT_VIEW cannot list announcements")
    void viewRequiresPermission() {
        fx.actingAs(MembershipRole.VENDOR, UUID.randomUUID());

        assertThatThrownBy(() -> fx.service.list(0, 20)).isInstanceOf(AuthorizationException.class);
    }

    // ------------------------------------------------------------------ helpers

    private static void assertRejected(Runnable call, String field) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ValidationException.class, e ->
                        assertThat(e.getFieldErrors()).extracting(ApiFieldError::field).contains(field));
    }

    private void assertNothingCreated() {
        assertThat(fx.store).isEmpty();
        assertThat(fx.sent).isEmpty();
        verify(fx.repo, never()).saveAndFlush(any());
        verify(fx.audit, never()).record(any());
    }
}
