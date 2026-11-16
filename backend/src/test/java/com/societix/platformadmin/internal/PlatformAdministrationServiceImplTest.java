package com.societix.platformadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.platformadmin.api.PlatformAdministrationService.PlatformMetricsView;
import com.societix.platformadmin.api.PlatformAdministrationService.SocietySnapshot;

/**
 * Unit tests for {@link PlatformAdministrationServiceImpl} — suspension, reactivation, audited
 * drill-down, and aggregate platform metrics (task 32.2; Req 1.14, 13.3-13.7, BR9).
 */
@DisplayName("PlatformAdministrationServiceImpl")
class PlatformAdministrationServiceImplTest {

    @Nested
    @DisplayName("suspendSociety")
    class Suspend {

        @Test
        @DisplayName("blocks sign-in while preserving all data and audits SOCIETY_SUSPENDED (Req 13.3, 13.5, BR9)")
        void suspendBlocksSignInButKeepsData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 7);

            fx.service.suspendSociety(id, "non-payment of subscription");

            // Suspended: the sign-in flow blocks any non-active society (Req 13.3, BR9).
            assertThat(fx.isActive(id)).isFalse();
            // BR9: not one data row was removed by the suspension.
            assertThat(fx.dataRows(id)).isEqualTo(7);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            AuditEntry e = captor.getValue();
            assertThat(e.action()).isEqualTo("SOCIETY_SUSPENDED");
            assertThat(e.targetType()).isEqualTo("Society");
            assertThat(e.targetId()).isEqualTo(id.toString());
            assertThat(e.societyIdOptional()).contains(id);
            assertThat(e.afterSummary()).contains("non-payment of subscription");
        }

        @Test
        @DisplayName("is idempotent on an already-suspended society and still records the action (Req 13.5)")
        void suspendIsIdempotent() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.suspendedSociety("Rose Villa", 3);

            fx.service.suspendSociety(id, "re-confirming suspension");

            assertThat(fx.isActive(id)).isFalse();
            assertThat(fx.dataRows(id)).isEqualTo(3);
            verify(fx.audit).record(any(AuditEntry.class));
        }

        @Test
        @DisplayName("an unknown society is not-found and nothing is audited (Req 13.5)")
        void unknownSocietyNotFound() {
            PlatformAdminFixture fx = new PlatformAdminFixture();

            assertThatThrownBy(() -> fx.service.suspendSociety(UUID.randomUUID(), "reason"))
                    .isInstanceOf(NotFoundException.class);

            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a missing reason is rejected and nothing changes or is audited")
        void reasonRequired() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 2);

            assertThatThrownBy(() -> fx.service.suspendSociety(id, "   "))
                    .isInstanceOf(ValidationException.class);

            assertThat(fx.isActive(id)).isTrue();
            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a non-platform-admin is denied before any change or audit (Req 3.2, 13.3)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.SOCIETY_ADMIN);
            UUID id = fx.activeSociety("Green Meadows", 5);

            assertThatThrownBy(() -> fx.service.suspendSociety(id, "reason"))
                    .isInstanceOf(AuthorizationException.class);

            assertThat(fx.isActive(id)).isTrue();
            assertThat(fx.dataRows(id)).isEqualTo(5);
            verifyNoInteractions(fx.audit);
        }
    }

    @Nested
    @DisplayName("reactivateSociety")
    class Reactivate {

        @Test
        @DisplayName("restores sign-in and audits SOCIETY_REACTIVATED (Req 13.4, 13.5)")
        void reactivateRestoresSignIn() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.suspendedSociety("Green Meadows", 4);

            fx.service.reactivateSociety(id, "subscription renewed");

            assertThat(fx.isActive(id)).isTrue();
            assertThat(fx.dataRows(id)).isEqualTo(4);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_REACTIVATED");
            assertThat(captor.getValue().societyIdOptional()).contains(id);
        }

        @Test
        @DisplayName("suspend then reactivate round-trips status while data is untouched (Req 13.3, 13.4, BR9)")
        void roundTripPreservesData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 9);

            fx.service.suspendSociety(id, "paused");
            assertThat(fx.isActive(id)).isFalse();
            fx.service.reactivateSociety(id, "resumed");
            assertThat(fx.isActive(id)).isTrue();

            assertThat(fx.dataRows(id)).isEqualTo(9);
        }

        @Test
        @DisplayName("a missing reason is rejected")
        void reasonRequired() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.suspendedSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.reactivateSociety(id, null))
                    .isInstanceOf(ValidationException.class);

            assertThat(fx.isActive(id)).isFalse();
            verifyNoInteractions(fx.audit);
        }

        @Test
        @DisplayName("a non-platform-admin is denied (Req 3.2)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.ACCOUNTANT);
            UUID id = fx.suspendedSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.reactivateSociety(id, "reason"))
                    .isInstanceOf(AuthorizationException.class);

            assertThat(fx.isActive(id)).isFalse();
            verifyNoInteractions(fx.audit);
        }
    }

    @Nested
    @DisplayName("drillDownIntoSociety")
    class DrillDown {

        @Test
        @DisplayName("writes the audit record BEFORE returning the society data (Req 13.6, 13.7, 1.14)")
        void auditsBeforeReturningData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 6);

            SocietySnapshot snapshot = fx.service.drillDownIntoSociety(id, "support investigation");

            assertThat(snapshot.societyId()).isEqualTo(id);
            assertThat(snapshot.name()).isEqualTo("Green Meadows");
            assertThat(snapshot.active()).isTrue();

            // Ordering: the audit write happens before the directory read (Req 13.7 "before access").
            InOrder order = inOrder(fx.audit, fx.directory);
            order.verify(fx.audit).record(any(AuditEntry.class));
            order.verify(fx.directory).findById(eq(id));

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_DRILLDOWN_ACCESSED");
            assertThat(captor.getValue().societyIdOptional()).contains(id);
        }

        @Test
        @DisplayName("records an audit entry on every drill-down, even for an unknown society (Req 13.7)")
        void auditsEvenWhenNotFound() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID unknown = UUID.randomUUID();

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(unknown, "reason"))
                    .isInstanceOf(NotFoundException.class);

            // The audit was written before the (failed) read: the access attempt is on record.
            verify(fx.audit).record(any(AuditEntry.class));
        }

        @Test
        @DisplayName("a missing reason is rejected before any audit or read")
        void reasonRequired() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(id, ""))
                    .isInstanceOf(ValidationException.class);

            verifyNoInteractions(fx.audit);
            verify(fx.directory, never()).findById(any());
        }

        @Test
        @DisplayName("a non-platform-admin is denied and nothing is audited or read (Req 1.14, 3.2)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.SOCIETY_ADMIN);
            UUID id = fx.activeSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(id, "reason"))
                    .isInstanceOf(AuthorizationException.class);

            verifyNoInteractions(fx.audit);
            verify(fx.directory, never()).findById(any());
        }
    }

    @Nested
    @DisplayName("platformMetrics")
    class Metrics {

        @Test
        @DisplayName("returns only aggregate counts across all societies with no per-society data (Req 13.6, 13.7)")
        void returnsAggregateOnly() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            fx.activeSociety("A", 1);
            fx.activeSociety("B", 2);
            fx.suspendedSociety("C", 3);

            PlatformMetricsView metrics = fx.service.platformMetrics();

            assertThat(metrics.totalSocieties()).isEqualTo(3);
            assertThat(metrics.activeSocieties()).isEqualTo(2);
            assertThat(metrics.suspendedSocieties()).isEqualTo(1);
            // The view type carries only three longs — there is no field through which a single
            // society's name or tenant-owned row could leak (Req 13.6).
        }

        @Test
        @DisplayName("counts are consistent: total equals active plus suspended")
        void totalEqualsActivePlusSuspended() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            fx.activeSociety("A", 0);
            fx.suspendedSociety("B", 0);
            fx.suspendedSociety("C", 0);

            PlatformMetricsView metrics = fx.service.platformMetrics();

            assertThat(metrics.totalSocieties())
                    .isEqualTo(metrics.activeSocieties() + metrics.suspendedSocieties());
        }

        @Test
        @DisplayName("a non-platform-admin is denied platform metrics (Req 3.2)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.AUDITOR);
            fx.activeSociety("A", 0);

            assertThatThrownBy(() -> fx.service.platformMetrics())
                    .isInstanceOf(AuthorizationException.class);
        }
    }
}
