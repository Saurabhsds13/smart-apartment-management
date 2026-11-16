package com.societix.visitor.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.visitor.api.VisitDecision;
import com.societix.visitor.api.VisitorLogFilter;
import com.societix.visitor.api.VisitorRecordView;
import com.societix.visitor.api.VisitorStatus;

/** Visitor entry/exit, validation, the visitor log, and tenant scoping (task 27.1; Req 10.1-10.7). */
@DisplayName("VisitorServiceImpl")
class VisitorServiceImplTest {

    private static final OffsetDateTime T0 = OffsetDateTime.ofInstant(VisitorFixture.START, ZoneOffset.UTC);

    private static String code(Throwable e) {
        return ((ValidationException) e).getFieldErrors().get(0).code();
    }

    private static String field(Throwable e) {
        return ((ValidationException) e).getFieldErrors().get(0).field();
    }

    @Nested
    @DisplayName("entry")
    class Entry {

        @Test
        @DisplayName("a guard records an entry: inside, server time, trimmed, audited (Req 10.1, 10.7)")
        void records() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);

            VisitorRecordView v = fx.service.recordEntry("  Ravi Kumar ", " 98765 43210 ", null);

            assertThat(v.status()).isEqualTo(VisitorStatus.INSIDE);
            assertThat(v.visitorName()).isEqualTo("Ravi Kumar");
            assertThat(v.contact()).isEqualTo("98765 43210");
            assertThat(v.entryAt()).isEqualTo(T0);
            assertThat(v.entryRecordedByUserId()).isEqualTo(fx.actorId());
            assertThat(v.exitAt()).isNull();
            assertThat(v.decision()).isNull();
            assertThat(fx.store.get(v.id()).getSocietyId()).isEqualTo(VisitorFixture.SOCIETY_A);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.ENTRY_RECORDED)
                    && e.societyId().equals(VisitorFixture.SOCIETY_A) && e.actorUserId().equals(fx.actorId())));
        }

        @Test
        @DisplayName("name 1-100 and contact up to 20 characters; blank contact means none (Req 10.1, 10.2)")
        void bounds() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);

            assertThatThrownBy(() -> fx.service.recordEntry("   ", null, null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(field(e)).isEqualTo("visitorName"))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("required"));
            assertThatThrownBy(() -> fx.service.recordEntry(null, null, null))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> fx.service.recordEntry("x".repeat(101), null, null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("too-long"));
            assertThatThrownBy(() -> fx.service.recordEntry("Asha", "1".repeat(21), null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(field(e)).isEqualTo("contact"));
            assertThat(fx.store).isEmpty();
            verify(fx.audit, never()).record(any());

            assertThat(fx.service.recordEntry("x".repeat(100), "1".repeat(20), null).visitorName()).hasSize(100);
            assertThat(fx.service.recordEntry("Asha", "   ", null).contact()).isNull();
            assertThat(fx.store).hasSize(2);
        }

        @Test
        @DisplayName("a flat of the society is linked; a missing or foreign flat is rejected (Req 10.3)")
        void flatLinkage() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID flat = fx.flatIn(VisitorFixture.SOCIETY_A);
            UUID foreign = fx.flatIn(VisitorFixture.SOCIETY_B);

            VisitorRecordView v = fx.service.recordEntry("Courier", null, flat);
            assertThat(v.flatId()).isEqualTo(flat);
            assertThat(v.flatIdentifier()).isNotNull();

            for (UUID bad : new UUID[] {foreign, UUID.randomUUID()}) {
                assertThatThrownBy(() -> fx.service.recordEntry("Courier", null, bad))
                        .isInstanceOf(ValidationException.class)
                        .satisfies(e -> assertThat(field(e)).isEqualTo("flatId"));
            }
            assertThat(fx.store).hasSize(1);
        }

        @Test
        @DisplayName("residents and accountants cannot record visitors")
        void denied() {
            for (MembershipRole role : new MembershipRole[] {MembershipRole.OWNER, MembershipRole.ACCOUNTANT}) {
                VisitorFixture fx = new VisitorFixture(role);
                assertThatThrownBy(() -> fx.service.recordEntry("Asha", null, null))
                        .isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).isEmpty();
            }
        }
    }

    @Nested
    @DisplayName("exit")
    class Exit {

        @Test
        @DisplayName("exit of an inside record stamps server time and exits it, audited (Req 10.4, 10.7)")
        void exits() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = fx.service.recordEntry("Asha", null, null).id();
            fx.advance(Duration.ofMinutes(45));
            UUID otherGuard = UUID.randomUUID();
            fx.actingAs(MembershipRole.SECURITY_GUARD, otherGuard);

            VisitorRecordView v = fx.service.recordExit(id);

            assertThat(v.status()).isEqualTo(VisitorStatus.EXITED);
            assertThat(v.exitAt()).isEqualTo(T0.plusMinutes(45));
            assertThat(v.exitRecordedByUserId()).isEqualTo(otherGuard);
            assertThat(v.entryAt()).isEqualTo(T0);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.EXIT_RECORDED)
                    && e.beforeSummary() != null && e.afterSummary().contains("EXITED")));
        }

        @Test
        @DisplayName("an exit without a matching open entry is rejected; nothing is created or changed (Req 10.5, Edge)")
        void noOpenEntry() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = fx.service.recordEntry("Asha", null, null).id();
            fx.service.recordExit(id);
            OffsetDateTime firstExit = fx.store.get(id).getExitAt();
            fx.advance(Duration.ofHours(1));

            assertThatThrownBy(() -> fx.service.recordExit(id))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(VisitorServiceImpl.NO_OPEN_ENTRY);
            assertThatThrownBy(() -> fx.service.recordExit(UUID.randomUUID()))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.recordExit(null))
                    .isInstanceOf(NotFoundException.class);

            assertThat(fx.store).hasSize(1);
            assertThat(fx.store.get(id).getExitAt()).isEqualTo(firstExit);
            verify(fx.audit, times(2)).record(any()); // the entry and the single successful exit
        }

        @Test
        @DisplayName("a record of another society cannot be exited (not-found) and stays inside")
        void otherSociety() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = fx.service.recordEntry("Asha", null, null).id();
            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID(), VisitorFixture.SOCIETY_B);

            assertThatThrownBy(() -> fx.service.recordExit(id)).isInstanceOf(NotFoundException.class);
            assertThat(fx.store.get(id).getStatus()).isEqualTo(VisitorStatus.INSIDE);
        }
    }

    @Nested
    @DisplayName("visitor log")
    class Log {

        @Test
        @DisplayName("staff see the society's log newest first, filtered by status, time, and flat (Req 10.6)")
        void filters() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID flat = fx.flatIn(VisitorFixture.SOCIETY_A);
            UUID first = fx.service.recordEntry("First", null, null).id();
            fx.advance(Duration.ofHours(1));
            UUID second = fx.service.recordEntry("Second", null, flat).id();
            fx.advance(Duration.ofHours(1));
            UUID third = fx.service.recordEntry("Third", null, null).id();
            fx.service.recordExit(first);
            fx.actingAs(MembershipRole.FACILITY_MANAGER, UUID.randomUUID());

            assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content())
                    .extracting(VisitorRecordView::id).containsExactly(third, second, first);
            assertThat(fx.service.log(new VisitorLogFilter(VisitorStatus.INSIDE, null, null, null), 0, 20).content())
                    .extracting(VisitorRecordView::id).containsExactly(third, second);
            assertThat(fx.service.log(new VisitorLogFilter(null, T0.plusMinutes(30), T0.plusMinutes(90), null), 0, 20)
                    .content()).extracting(VisitorRecordView::id).containsExactly(second);
            assertThat(fx.service.log(new VisitorLogFilter(null, null, null, flat), 0, 20).content())
                    .extracting(VisitorRecordView::id).containsExactly(second);
            assertThat(fx.service.get(first).status()).isEqualTo(VisitorStatus.EXITED);
            assertThatThrownBy(() -> fx.service.log(new VisitorLogFilter(null, T0, T0.minusDays(1), null), 0, 20))
                    .isInstanceOf(ValidationException.class);
        }

        @Test
        @DisplayName("another society's records are invisible, even to its admin (Req 10.6)")
        void tenantScoped() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = fx.service.recordEntry("Asha", null, null).id();
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), VisitorFixture.SOCIETY_B);

            assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content()).isEmpty();
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
        }

        @Test
        @DisplayName("roles without the log grant are denied; an ASSIGNED-only grant sees nothing")
        void scopes() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = fx.service.recordEntry("Asha", null, null).id();

            fx.actingAs(MembershipRole.OWNER, UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.log(VisitorLogFilter.none(), 0, 20))
                    .isInstanceOf(AuthorizationException.class);

            fx.actingAs(MembershipRole.AUDITOR, UUID.randomUUID());
            assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content()).isEmpty();
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    @DisplayName("approval coordination")
    class Approval {

        private final UUID owner = UUID.randomUUID();
        private final UUID tenant = UUID.randomUUID();

        /** A guard records a flat-linked entry for a flat occupied by {@link #owner} and {@link #tenant}. */
        private UUID arrival(VisitorFixture fx, UUID flat) {
            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID());
            return fx.service.recordEntry("Ravi Kumar", "9876543210", flat).id();
        }

        private VisitorFixture fixtureWithFlat() {
            return new VisitorFixture(MembershipRole.SECURITY_GUARD);
        }

        private UUID occupiedFlat(VisitorFixture fx) {
            UUID flat = fx.flatOccupiedBy(owner);
            fx.occupy(flat, tenant);
            return flat;
        }

        @Test
        @DisplayName("a flat-linked entry notifies each distinct active resident once, without the contact (Req 11.1)")
        void notifiesResidents() {
            VisitorFixture fx = fixtureWithFlat();
            UUID flat = occupiedFlat(fx);
            fx.flatOccupiedBy(UUID.randomUUID()); // a resident of another flat is not notified

            UUID id = arrival(fx, flat);

            assertThat(fx.sent).extracting(VisitorFixture.Sent::recipient).containsExactlyInAnyOrder(owner, tenant);
            assertThat(fx.sent).allSatisfy(s -> {
                assertThat(s.societyId()).isEqualTo(VisitorFixture.SOCIETY_A);
                assertThat(s.payload().type()).isEqualTo(VisitorServiceImpl.ARRIVED_NOTIFICATION);
                assertThat(s.payload().data()).containsEntry("visitorRecordId", id.toString());
                assertThat(s.payload().body()).contains("Ravi Kumar").doesNotContain("9876543210");
                assertThat(s.payload().data().values()).noneMatch(v -> v.contains("9876543210"));
            });
        }

        @Test
        @DisplayName("an entry without a flat, or for an unoccupied flat, notifies nobody (Req 11.1)")
        void noFlatNoNotification() {
            VisitorFixture fx = fixtureWithFlat();
            fx.service.recordEntry("Courier", null, null);
            fx.service.recordEntry("Courier", null, fx.flatIn(VisitorFixture.SOCIETY_A));
            assertThat(fx.sent).isEmpty();
        }

        @Test
        @DisplayName("a resident of the flat records one decision with server time; audited; guard notified (Req 11.2)")
        void decides() {
            VisitorFixture fx = fixtureWithFlat();
            UUID flat = occupiedFlat(fx);
            UUID id = arrival(fx, flat);
            UUID guard = fx.store.get(id).getEntryRecordedByUserId();
            fx.sent.clear();
            fx.advance(Duration.ofMinutes(3));
            fx.actingAs(MembershipRole.TENANT_RESIDENT, tenant);

            VisitorRecordView v = fx.service.decide(id, VisitDecision.APPROVED);

            assertThat(v.decision()).isEqualTo(VisitDecision.APPROVED);
            assertThat(v.decisionAt()).isEqualTo(T0.plusMinutes(3));
            assertThat(fx.store.get(id).getDecidedByUserId()).isEqualTo(tenant);
            assertThat(v.status()).isEqualTo(VisitorStatus.INSIDE);
            verify(fx.audit).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.DECISION_RECORDED)
                    && e.actorUserId().equals(tenant) && e.societyId().equals(VisitorFixture.SOCIETY_A)
                    && e.beforeSummary() != null && e.afterSummary().contains("APPROVED")));
            assertThat(fx.sent).singleElement().satisfies(s -> {
                assertThat(s.recipient()).isEqualTo(guard);
                assertThat(s.payload().type()).isEqualTo(VisitorServiceImpl.DECIDED_NOTIFICATION);
                assertThat(s.payload().data()).containsEntry("decision", "APPROVED");
            });
        }

        @Test
        @DisplayName("a second decision is rejected with 409 and the original decision stands (Req 11.3)")
        void secondDecisionRejected() {
            VisitorFixture fx = fixtureWithFlat();
            UUID id = arrival(fx, occupiedFlat(fx));
            fx.actingAs(MembershipRole.OWNER, owner);
            fx.service.decide(id, VisitDecision.DENIED);
            OffsetDateTime at = fx.store.get(id).getDecisionAt();
            fx.advance(Duration.ofMinutes(1));

            for (UUID who : new UUID[] {owner, tenant}) {
                fx.actingAs(MembershipRole.OWNER, who);
                assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                        .isInstanceOf(ConflictException.class)
                        .hasMessage(VisitorServiceImpl.ALREADY_DECIDED);
            }
            VisitorRecord r = fx.store.get(id);
            assertThat(r.getDecision()).isEqualTo(VisitDecision.DENIED);
            assertThat(r.getDecisionAt()).isEqualTo(at);
            assertThat(r.getDecidedByUserId()).isEqualTo(owner);
            verify(fx.audit, times(1)).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.DECISION_RECORDED)));
        }

        @Test
        @DisplayName("a concurrent decision losing the optimistic-lock race is a 409 and is not audited")
        void raceLoses() {
            VisitorFixture fx = fixtureWithFlat();
            UUID id = arrival(fx, occupiedFlat(fx));
            fx.sent.clear();
            doThrow(new ObjectOptimisticLockingFailureException(VisitorRecord.class, id))
                    .when(fx.repo).saveAndFlush(any(VisitorRecord.class));
            fx.actingAs(MembershipRole.OWNER, owner);

            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(ConflictException.class);
            verify(fx.audit, never()).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.DECISION_RECORDED)));
            assertThat(fx.sent).isEmpty();
        }

        @Test
        @DisplayName("an actor not associated with the flat, or a no-flat visit, is rejected (403); nothing changes (Req 11.4)")
        void notAssociated() {
            VisitorFixture fx = fixtureWithFlat();
            UUID id = arrival(fx, occupiedFlat(fx));
            UUID noFlat = fx.service.recordEntry("Courier", null, null).id();
            UUID neighbour = UUID.randomUUID();
            fx.flatOccupiedBy(neighbour);

            fx.actingAs(MembershipRole.OWNER, neighbour);
            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(AuthorizationException.class);
            fx.actingAs(MembershipRole.OWNER, owner);
            assertThatThrownBy(() -> fx.service.decide(noFlat, VisitDecision.APPROVED))
                    .isInstanceOf(AuthorizationException.class);
            // Staff cannot decide on residents' behalf.
            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(AuthorizationException.class);

            assertThat(fx.store.get(id).getDecision()).isNull();
            assertThat(fx.store.get(noFlat).getDecision()).isNull();
            verify(fx.audit, never()).record(argThat((AuditEntry e) -> e.action().equals(VisitorServiceImpl.DECISION_RECORDED)));
        }

        @Test
        @DisplayName("another society's record is not-found; a missing decision is invalid; an exited visit cannot be decided")
        void otherCases() {
            VisitorFixture fx = fixtureWithFlat();
            UUID flat = occupiedFlat(fx);
            UUID id = arrival(fx, flat);

            fx.actingAs(MembershipRole.OWNER, owner, VisitorFixture.SOCIETY_B);
            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(NotFoundException.class);

            fx.actingAs(MembershipRole.OWNER, owner);
            assertThatThrownBy(() -> fx.service.decide(id, null)).isInstanceOf(ValidationException.class);

            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID());
            fx.service.recordExit(id);
            fx.actingAs(MembershipRole.OWNER, owner);
            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(VisitorServiceImpl.ALREADY_EXITED);
            assertThat(fx.store.get(id).getDecision()).isNull();
        }

        @Test
        @DisplayName("a resident can view a visit to their own flat, but not others' visits or the log")
        void residentView() {
            VisitorFixture fx = fixtureWithFlat();
            UUID id = arrival(fx, occupiedFlat(fx));
            UUID other = arrival(fx, fx.flatIn(VisitorFixture.SOCIETY_A));
            UUID noFlat = fx.service.recordEntry("Courier", null, null).id();

            fx.actingAs(MembershipRole.TENANT_RESIDENT, tenant);
            assertThat(fx.service.get(id).visitorName()).isEqualTo("Ravi Kumar");
            assertThatThrownBy(() -> fx.service.get(other)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.get(noFlat)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.log(VisitorLogFilter.none(), 0, 20))
                    .isInstanceOf(AuthorizationException.class);

            fx.actingAs(MembershipRole.ACCOUNTANT, UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(AuthorizationException.class);
        }
    }
}
