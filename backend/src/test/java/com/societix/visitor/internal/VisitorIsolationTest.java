package com.societix.visitor.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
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
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.identity.api.MembershipRole;
import com.societix.visitor.api.VisitDecision;
import com.societix.visitor.api.VisitorLogFilter;
import com.societix.visitor.api.VisitorRecordView;
import com.societix.visitor.api.VisitorStatus;

/**
 * Authorization and tenant-isolation cases for visitors (task 27.3; Req 10.5, 10.6, 10.7, 11.4).
 * Complements {@link VisitorServiceImplTest}: every rejection is checked for the absence of side
 * effects (no save, no audit, no notification, record state unchanged), and role outcomes are
 * derived from the {@link PermissionMatrix} rather than a hand-written role list.
 */
@DisplayName("Visitor authorization and tenant isolation")
class VisitorIsolationTest {

    private static final UUID A = VisitorFixture.SOCIETY_A;
    private static final UUID B = VisitorFixture.SOCIETY_B;
    private static final OffsetDateTime T0 = OffsetDateTime.ofInstant(VisitorFixture.START, ZoneOffset.UTC);

    /** Distinctive personal data, so a leak into an audit summary cannot match by accident. */
    private static final String NAME = "Zephyrine Quill";
    private static final String CONTACT = "+91 55501 99887";

    /** A visitor entry in society A recorded by a fresh guard; leaves the fixture acting as that guard. */
    private static UUID entryInA(VisitorFixture fx, UUID flat) {
        fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID());
        return fx.service.recordEntry(NAME, CONTACT, flat).id();
    }

    /** Every mutable field of a record. */
    private static List<Object> state(VisitorRecord r) {
        return Arrays.asList(r.getStatus(), r.getExitAt(), r.getExitRecordedByUserId(),
                r.getDecision(), r.getDecisionAt(), r.getDecidedByUserId());
    }

    private static void forgetSetup(VisitorFixture fx) {
        clearInvocations(fx.audit, fx.notifications, fx.repo);
        fx.sent.clear();
    }

    /** Nothing was written, audited, or notified since {@link #forgetSetup}. */
    private static void assertNoSideEffects(VisitorFixture fx) {
        verify(fx.repo, never()).saveAndFlush(any(VisitorRecord.class));
        verifyNoInteractions(fx.audit, fx.notifications);
        assertThat(fx.sent).isEmpty();
    }

    private static boolean permitted(MembershipRole role, Permission permission) {
        return PermissionMatrix.isPermitted(role, permission);
    }

    @Nested
    @DisplayName("exit without a matching open entry (Req 10.5)")
    class Exit {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER", "SECURITY_GUARD"})
        @DisplayName("a random id, a null id, an exited record, and a double exit are rejected; nothing changes")
        void noOpenEntry(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID inside = entryInA(fx, null);
            UUID exited = entryInA(fx, fx.flatIn(A));
            fx.actingAs(role, UUID.randomUUID());
            fx.service.recordExit(exited);
            List<Object> insideBefore = state(fx.store.get(inside));
            List<Object> exitedBefore = state(fx.store.get(exited));
            fx.advance(Duration.ofMinutes(10));
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.recordExit(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.recordExit(null)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.recordExit(exited))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(VisitorServiceImpl.NO_OPEN_ENTRY);

            assertThat(fx.store).hasSize(2);
            assertThat(state(fx.store.get(inside))).isEqualTo(insideBefore);
            assertThat(state(fx.store.get(exited))).isEqualTo(exitedBefore);
            assertNoSideEffects(fx);
        }

        @Test
        @DisplayName("a double exit records exactly one exit and one exit audit")
        void doubleExit() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = entryInA(fx, null);
            UUID firstGuard = fx.actorId();
            forgetSetup(fx);

            fx.service.recordExit(id);
            fx.advance(Duration.ofMinutes(5));
            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID());
            assertThatThrownBy(() -> fx.service.recordExit(id)).isInstanceOf(ConflictException.class);

            VisitorRecord r = fx.store.get(id);
            assertThat(r.getExitAt()).isEqualTo(T0);
            assertThat(r.getExitRecordedByUserId()).isEqualTo(firstGuard);
            verify(fx.repo, times(1)).saveAndFlush(any(VisitorRecord.class));
            verify(fx.audit, times(1)).record(any());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER", "SECURITY_GUARD"})
        @DisplayName("society-B staff get not-found for A's inside AND exited records (state never disclosed)")
        void foreignRecord(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID inside = entryInA(fx, fx.flatIn(A));
            UUID exited = entryInA(fx, null);
            fx.service.recordExit(exited);
            List<Object> insideBefore = state(fx.store.get(inside));
            List<Object> exitedBefore = state(fx.store.get(exited));
            fx.actingAs(role, UUID.randomUUID(), B);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.recordExit(inside)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.recordExit(exited)).isInstanceOf(NotFoundException.class);

            assertThat(fx.store).hasSize(2);
            assertThat(state(fx.store.get(inside))).isEqualTo(insideBefore);
            assertThat(state(fx.store.get(exited))).isEqualTo(exitedBefore);
            assertNoSideEffects(fx);
        }
    }

    @Nested
    @DisplayName("visitor log scoped to the Tenant_Context (Req 10.6)")
    class LogScope {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER", "SECURITY_GUARD"})
        @DisplayName("society B's log never contains A's records, under any filter")
        void filtersNeverWiden(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID flatA = fx.flatIn(A);
            UUID flatB = fx.flatIn(B);
            UUID aInside = entryInA(fx, flatA);
            fx.advance(Duration.ofMinutes(10));
            fx.actingAs(MembershipRole.SECURITY_GUARD, UUID.randomUUID(), B);
            UUID bInside = fx.service.recordEntry("B visitor", null, flatB).id();
            fx.advance(Duration.ofMinutes(10));
            UUID bExited = fx.service.recordEntry("B courier", null, null).id();
            fx.service.recordExit(bExited);
            fx.advance(Duration.ofMinutes(10));
            UUID aExited = entryInA(fx, null);
            fx.service.recordExit(aExited);
            fx.actingAs(role, UUID.randomUUID(), B);

            assertThat(ids(fx, VisitorLogFilter.none())).containsExactly(bExited, bInside);
            assertThat(ids(fx, new VisitorLogFilter(VisitorStatus.INSIDE, null, null, null))).containsExactly(bInside);
            assertThat(ids(fx, new VisitorLogFilter(VisitorStatus.EXITED, null, null, null))).containsExactly(bExited);
            assertThat(ids(fx, new VisitorLogFilter(null, T0.minusDays(1), T0.plusDays(1), null)))
                    .containsExactly(bExited, bInside);
            // A window holding only A's entries yields nothing in B.
            assertThat(ids(fx, new VisitorLogFilter(null, T0, T0.plusMinutes(5), null))).isEmpty();
            assertThat(ids(fx, new VisitorLogFilter(null, T0.plusMinutes(30), T0.plusMinutes(35), null))).isEmpty();
            // A flat filter naming A's flat, or an unknown flat, returns empty instead of A's records.
            assertThat(ids(fx, new VisitorLogFilter(null, null, null, flatA))).isEmpty();
            assertThat(ids(fx, new VisitorLogFilter(VisitorStatus.INSIDE, null, null, flatA))).isEmpty();
            assertThat(ids(fx, new VisitorLogFilter(null, null, null, UUID.randomUUID()))).isEmpty();
            assertThat(ids(fx, new VisitorLogFilter(null, null, null, flatB))).containsExactly(bInside);

            for (UUID foreign : new UUID[] {aInside, aExited}) {
                assertThatThrownBy(() -> fx.service.get(foreign)).isInstanceOf(NotFoundException.class);
            }
            assertThat(fx.service.get(bInside).id()).isEqualTo(bInside);
        }

        @Test
        @DisplayName("reading the log or a record writes nothing and audits nothing")
        void readsHaveNoSideEffects() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = entryInA(fx, null);
            fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID());
            forgetSetup(fx);

            fx.service.log(VisitorLogFilter.none(), 0, 20);
            fx.service.get(id);
            assertNoSideEffects(fx);
        }

        private List<UUID> ids(VisitorFixture fx, VisitorLogFilter filter) {
            return fx.service.log(filter, 0, 50).content().stream().map(VisitorRecordView::id).toList();
        }
    }

    @Nested
    @DisplayName("a society-B actor and a society-A record (Req 10.6, 11.4)")
    class CrossTenant {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("every role is refused get/exit/decide and its log excludes the record")
        void everyRole(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID user = UUID.randomUUID();
            UUID flatA = fx.flatOccupiedBy(user); // the same user resides in A's flat
            UUID id = entryInA(fx, flatA);
            List<Object> before = state(fx.store.get(id));
            fx.actingAs(role, user, B);
            forgetSetup(fx);

            boolean logViewer = permitted(role, Permission.VISITOR_LOG_VIEW);
            boolean decider = permitted(role, Permission.VISIT_DECIDE);
            boolean recorder = permitted(role, Permission.VISITOR_RECORD);

            assertThatThrownBy(() -> fx.service.get(id))
                    .isInstanceOf(logViewer || decider ? NotFoundException.class : AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.recordExit(id))
                    .isInstanceOf(recorder ? NotFoundException.class : AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                    .isInstanceOf(decider ? NotFoundException.class : AuthorizationException.class);
            if (logViewer) {
                assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content()).isEmpty();
                assertThat(fx.service.log(new VisitorLogFilter(VisitorStatus.INSIDE, T0.minusDays(1),
                        T0.plusDays(1), flatA), 0, 20).content()).isEmpty();
            } else {
                assertThatThrownBy(() -> fx.service.log(VisitorLogFilter.none(), 0, 20))
                        .isInstanceOf(AuthorizationException.class);
            }

            assertThat(state(fx.store.get(id))).isEqualTo(before);
            assertNoSideEffects(fx);
        }
    }

    @Nested
    @DisplayName("role outcomes derived from the Permission Matrix")
    class MatrixDenials {

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("recording an entry is allowed exactly for roles holding VISITOR_RECORD")
        void recordEntry(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(role);
            UUID flat = fx.flatOccupiedBy(UUID.randomUUID());

            if (permitted(role, Permission.VISITOR_RECORD)) {
                assertThat(fx.service.recordEntry(NAME, null, flat).status()).isEqualTo(VisitorStatus.INSIDE);
                assertThat(fx.store).hasSize(1);
            } else {
                assertThatThrownBy(() -> fx.service.recordEntry(NAME, null, flat))
                        .isInstanceOf(AuthorizationException.class);
                assertThat(fx.store).isEmpty();
                assertNoSideEffects(fx);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("recording an exit is allowed exactly for roles holding VISITOR_RECORD")
        void recordExit(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID id = entryInA(fx, null);
            List<Object> before = state(fx.store.get(id));
            fx.actingAs(role, UUID.randomUUID());
            forgetSetup(fx);

            if (permitted(role, Permission.VISITOR_RECORD)) {
                assertThat(fx.service.recordExit(id).status()).isEqualTo(VisitorStatus.EXITED);
            } else {
                assertThatThrownBy(() -> fx.service.recordExit(id)).isInstanceOf(AuthorizationException.class);
                assertThat(state(fx.store.get(id))).isEqualTo(before);
                assertNoSideEffects(fx);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("the log: SOCIETY scope sees the record, ASSIGNED sees nothing, no grant is forbidden")
        void log(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID user = UUID.randomUUID();
            UUID id = entryInA(fx, fx.flatOccupiedBy(user));
            fx.actingAs(role, user);
            forgetSetup(fx);

            PermissionScope scope = PermissionMatrix.scopeFor(role, Permission.VISITOR_LOG_VIEW);
            if (scope == PermissionScope.NONE) {
                assertThatThrownBy(() -> fx.service.log(VisitorLogFilter.none(), 0, 20))
                        .isInstanceOf(AuthorizationException.class);
            } else if (scope == PermissionScope.SOCIETY) {
                assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content())
                        .extracting(VisitorRecordView::id).containsExactly(id);
            } else {
                assertThat(fx.service.log(VisitorLogFilter.none(), 0, 20).content()).isEmpty();
            }
            assertNoSideEffects(fx);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("getting a record of the actor's own flat: log viewers and deciders only")
        void get(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID user = UUID.randomUUID();
            UUID id = entryInA(fx, fx.flatOccupiedBy(user));
            fx.actingAs(role, user);

            PermissionScope logScope = PermissionMatrix.scopeFor(role, Permission.VISITOR_LOG_VIEW);
            if (logScope == PermissionScope.SOCIETY || (logScope == PermissionScope.NONE
                    && permitted(role, Permission.VISIT_DECIDE))) {
                assertThat(fx.service.get(id).id()).isEqualTo(id);
            } else if (logScope != PermissionScope.NONE) {
                assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            } else {
                assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(AuthorizationException.class);
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(MembershipRole.class)
        @DisplayName("deciding, even while associated with the flat, needs VISIT_DECIDE (Req 11.4)")
        void decide(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID user = UUID.randomUUID();
            UUID id = entryInA(fx, fx.flatOccupiedBy(user));
            List<Object> before = state(fx.store.get(id));
            fx.actingAs(role, user);
            forgetSetup(fx);

            if (permitted(role, Permission.VISIT_DECIDE)) {
                assertThat(fx.service.decide(id, VisitDecision.DENIED).decision()).isEqualTo(VisitDecision.DENIED);
            } else {
                assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED))
                        .isInstanceOf(AuthorizationException.class);
                assertThat(state(fx.store.get(id))).isEqualTo(before);
                assertNoSideEffects(fx);
            }
        }
    }

    @Nested
    @DisplayName("residents and their flats (Req 11.4)")
    class Residents {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT"})
        @DisplayName("a resident sees only their active flats' visits and loses access when the association ends")
        void activeFlatsOnly(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID user = UUID.randomUUID();
            UUID home = fx.flatOccupiedBy(user);
            UUID second = fx.flatOccupiedBy(user);
            UUID homeVisit = entryInA(fx, home);
            UUID secondVisit = entryInA(fx, second);
            UUID neighbourVisit = entryInA(fx, fx.flatOccupiedBy(UUID.randomUUID()));
            UUID noFlatVisit = entryInA(fx, null);
            fx.actingAs(role, user);

            assertThat(fx.service.get(homeVisit).id()).isEqualTo(homeVisit);
            assertThat(fx.service.get(secondVisit).id()).isEqualTo(secondVisit);
            for (UUID hidden : new UUID[] {neighbourVisit, noFlatVisit}) {
                assertThatThrownBy(() -> fx.service.get(hidden)).isInstanceOf(NotFoundException.class);
            }

            fx.occupants.get(home).remove(user); // moved out of home
            List<Object> before = state(fx.store.get(homeVisit));
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.get(homeVisit)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.decide(homeVisit, VisitDecision.APPROVED))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(state(fx.store.get(homeVisit))).isEqualTo(before);
            assertNoSideEffects(fx);
            assertThat(fx.service.get(secondVisit).id()).isEqualTo(secondVisit);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"OWNER", "TENANT_RESIDENT"})
        @DisplayName("a non-associated resident is refused (403) even on a decided or exited visit; nothing changes")
        void notAssociatedRegardlessOfState(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID resident = UUID.randomUUID();
            UUID flat = fx.flatOccupiedBy(resident);
            UUID decided = entryInA(fx, flat);
            UUID exited = entryInA(fx, flat);
            UUID open = entryInA(fx, flat);
            fx.service.recordExit(exited);
            fx.actingAs(MembershipRole.OWNER, resident);
            fx.service.decide(decided, VisitDecision.APPROVED);
            List<Object> decidedBefore = state(fx.store.get(decided));
            List<Object> exitedBefore = state(fx.store.get(exited));
            List<Object> openBefore = state(fx.store.get(open));

            UUID neighbour = UUID.randomUUID();
            fx.flatOccupiedBy(neighbour);
            UUID former = UUID.randomUUID();
            fx.occupy(flat, former);
            fx.occupants.get(flat).remove(former);
            UUID residentOfB = UUID.randomUUID();
            fx.occupants.computeIfAbsent(fx.flatIn(B), f -> new java.util.HashSet<>()).add(residentOfB);
            forgetSetup(fx);

            for (UUID outsider : new UUID[] {neighbour, former, residentOfB}) {
                fx.actingAs(role, outsider);
                for (UUID id : new UUID[] {decided, exited, open}) {
                    assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.DENIED))
                            .isInstanceOf(AuthorizationException.class);
                }
            }
            assertThat(state(fx.store.get(decided))).isEqualTo(decidedBefore);
            assertThat(state(fx.store.get(exited))).isEqualTo(exitedBefore);
            assertThat(state(fx.store.get(open))).isEqualTo(openBefore);
            assertNoSideEffects(fx);
        }

        @Test
        @DisplayName("a resident of the flat acting in another society cannot decide (not-found)")
        void residentInOtherContext() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID resident = UUID.randomUUID();
            UUID id = entryInA(fx, fx.flatOccupiedBy(resident));
            List<Object> before = state(fx.store.get(id));
            fx.actingAs(MembershipRole.OWNER, resident, B);
            forgetSetup(fx);

            assertThatThrownBy(() -> fx.service.decide(id, VisitDecision.APPROVED)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> fx.service.get(id)).isInstanceOf(NotFoundException.class);
            assertThat(state(fx.store.get(id))).isEqualTo(before);
            assertNoSideEffects(fx);
        }
    }

    @Nested
    @DisplayName("audit records (Req 10.7)")
    class Audit {

        @Test
        @DisplayName("entry, decision, and exit each write one exact audit entry without the visitor's name or contact")
        void lifecycle() {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            UUID resident = UUID.randomUUID();
            UUID flat = fx.flatOccupiedBy(resident);
            UUID id = entryInA(fx, flat);
            UUID entryGuard = fx.actorId();
            fx.advance(Duration.ofMinutes(2));
            fx.actingAs(MembershipRole.TENANT_RESIDENT, resident);
            fx.service.decide(id, VisitDecision.APPROVED);
            fx.advance(Duration.ofMinutes(30));
            UUID exitActor = UUID.randomUUID();
            fx.actingAs(MembershipRole.FACILITY_MANAGER, exitActor);
            fx.service.recordExit(id);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit, times(3)).record(captor.capture());
            List<AuditEntry> entries = captor.getAllValues();

            assertThat(entries).extracting(AuditEntry::action).containsExactly(
                    VisitorServiceImpl.ENTRY_RECORDED,
                    VisitorServiceImpl.DECISION_RECORDED,
                    VisitorServiceImpl.EXIT_RECORDED);
            assertThat(entries).extracting(AuditEntry::actorUserId).containsExactly(entryGuard, resident, exitActor);
            assertThat(entries).allSatisfy(e -> {
                assertThat(e.societyId()).isEqualTo(A);
                assertThat(e.targetType()).isEqualTo("VisitorRecord");
                assertThat(e.targetId()).isEqualTo(id.toString());
                assertThat(e.afterSummary()).isNotNull();
                for (String summary : new String[] {e.beforeSummary(), e.afterSummary()}) {
                    if (summary != null) {
                        assertThat(summary).doesNotContain(NAME, "Zephyrine", "Quill", CONTACT, "55501", "99887");
                    }
                }
            });
            assertThat(entries.get(0).beforeSummary()).isNull();
            assertThat(entries.get(0).afterSummary()).contains("INSIDE").contains(flat.toString());
            assertThat(entries.get(1).beforeSummary()).isNotNull();
            assertThat(entries.get(1).afterSummary()).contains("APPROVED");
            assertThat(entries.get(2).beforeSummary()).contains("INSIDE");
            assertThat(entries.get(2).afterSummary()).contains("EXITED");
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = MembershipRole.class, names = {"SOCIETY_ADMIN", "FACILITY_MANAGER", "SECURITY_GUARD"})
        @DisplayName("audit entries carry the actor's own Society, never another")
        void ownSociety(MembershipRole role) {
            VisitorFixture fx = new VisitorFixture(MembershipRole.SECURITY_GUARD);
            entryInA(fx, null);
            UUID actor = UUID.randomUUID();
            fx.actingAs(role, actor, B);
            forgetSetup(fx);

            UUID id = fx.service.recordEntry(NAME, CONTACT, null).id();
            fx.service.recordExit(id);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit, times(2)).record(captor.capture());
            assertThat(captor.getAllValues()).extracting(AuditEntry::action)
                    .containsExactly(VisitorServiceImpl.ENTRY_RECORDED, VisitorServiceImpl.EXIT_RECORDED);
            assertThat(captor.getAllValues()).allSatisfy(e -> {
                assertThat(e.societyId()).isEqualTo(B);
                assertThat(e.actorUserId()).isEqualTo(actor);
                assertThat(e.targetId()).isEqualTo(id.toString());
            });
            assertThat(fx.store.get(id).getSocietyId()).isEqualTo(B);
        }
    }
}
