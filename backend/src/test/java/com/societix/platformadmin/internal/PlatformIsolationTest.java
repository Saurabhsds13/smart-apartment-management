package com.societix.platformadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.lang.reflect.RecordComponent;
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
 * Tenant-isolation tests for the platform-administration surface (task 32.4; Req 1.14, 13.5, 13.6,
 * 13.7, BR9).
 *
 * <p>These complement {@link PlatformAdministrationServiceImplTest} by focusing on the
 * cross-tenant-leak guarantees rather than per-operation happy paths:
 * <ul>
 *   <li>aggregate metrics expose only counts, never a single society's row (Req 1.14, 13.7);</li>
 *   <li>a drill-down records its audit entry <em>before</em> any society data is read (Req 13.6);</li>
 *   <li>suspension is a status flip that preserves all tenant-owned data (Req 13.5, BR9); and</li>
 *   <li>every platform operation is denied to a non-platform-admin (Req 1.14, 3.2).</li>
 * </ul>
 */
@DisplayName("Platform-admin tenant isolation")
class PlatformIsolationTest {

    @Nested
    @DisplayName("aggregate metrics expose no tenant rows")
    class Metrics {

        @Test
        @DisplayName("returns counts consistent with the seeded set and nothing per-society (Req 1.14, 13.7)")
        void returnsOnlyAggregateCounts() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            // Distinct per-society data so a leak would be visible if it occurred.
            fx.activeSociety("Green Meadows", 11);
            fx.activeSociety("Rose Villa", 22);
            fx.activeSociety("Palm Court", 33);
            fx.suspendedSociety("Old Mill", 44);
            fx.suspendedSociety("Cedar Heights", 55);

            PlatformMetricsView metrics = fx.service.platformMetrics();

            assertThat(metrics.totalSocieties()).as("total matches seeded count").isEqualTo(5);
            assertThat(metrics.activeSocieties()).as("active matches seeded active count").isEqualTo(3);
            assertThat(metrics.suspendedSocieties()).as("suspended matches seeded suspended count").isEqualTo(2);
            assertThat(metrics.totalSocieties())
                    .as("total equals active plus suspended")
                    .isEqualTo(metrics.activeSocieties() + metrics.suspendedSocieties());
        }

        @Test
        @DisplayName("the metrics view's shape is counts-only — no field can carry a tenant row (Req 13.7)")
        void metricsViewShapeIsCountsOnly() {
            // The view is the only thing the metrics path can return. Proving it is three scalar
            // longs proves no per-society name / resident / flat row can ride along.
            RecordComponent[] components = PlatformMetricsView.class.getRecordComponents();
            assertThat(components).as("PlatformMetricsView is a record").isNotNull();
            assertThat(components).extracting(RecordComponent::getName)
                    .containsExactly("totalSocieties", "activeSocieties", "suspendedSocieties");
            assertThat(components).allSatisfy(c ->
                    assertThat(c.getType()).as("every metrics field is a scalar long").isEqualTo(long.class));
        }

        @Test
        @DisplayName("a non-platform-admin is denied platform metrics (Req 1.14, 3.2)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.SOCIETY_ADMIN);
            fx.activeSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.platformMetrics())
                    .isInstanceOf(AuthorizationException.class);
        }
    }

    @Nested
    @DisplayName("drill-down audits before returning data")
    class DrillDown {

        @Test
        @DisplayName("writes the SOCIETY_DRILLDOWN_ACCESSED audit record before the society read (Req 13.6)")
        void auditsBeforeReturningData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 9);

            SocietySnapshot snapshot = fx.service.drillDownIntoSociety(id, "support investigation");

            assertThat(snapshot.societyId()).isEqualTo(id);
            assertThat(snapshot.name()).isEqualTo("Green Meadows");
            assertThat(snapshot.active()).isTrue();

            // The audit write must precede the directory read (no access without a preceding record).
            InOrder order = inOrder(fx.audit, fx.directory);
            order.verify(fx.audit).record(any(AuditEntry.class));
            order.verify(fx.directory).findById(eq(id));

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_DRILLDOWN_ACCESSED");
            assertThat(captor.getValue().societyIdOptional()).contains(id);
        }

        @Test
        @DisplayName("a drill-down with no reason is rejected before any audit or read (Req 13.6)")
        void missingReasonRejected() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(id, "  "))
                    .isInstanceOf(ValidationException.class);

            verifyNoInteractions(fx.audit);
            verify(fx.directory, never()).findById(any());
        }

        @Test
        @DisplayName("a non-platform-admin is denied and nothing is audited or read (Req 1.14)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture fx = new PlatformAdminFixture().actingAs(MembershipRole.ACCOUNTANT);
            UUID id = fx.activeSociety("Green Meadows", 1);

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(id, "reason"))
                    .isInstanceOf(AuthorizationException.class);

            verifyNoInteractions(fx.audit);
            verify(fx.directory, never()).findById(any());
        }

        @Test
        @DisplayName("a drill-down into a non-existent society still audits the attempt before failing (Req 13.6)")
        void unknownSocietyStillAudited() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID unknown = UUID.randomUUID();

            assertThatThrownBy(() -> fx.service.drillDownIntoSociety(unknown, "looking into a bad id"))
                    .isInstanceOf(NotFoundException.class);

            // The access attempt is on record even though the read found nothing: the audit write
            // happened before the (empty) directory read.
            InOrder order = inOrder(fx.audit, fx.directory);
            order.verify(fx.audit).record(any(AuditEntry.class));
            order.verify(fx.directory).findById(eq(unknown));

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_DRILLDOWN_ACCESSED");
            assertThat(captor.getValue().societyIdOptional()).contains(unknown);
        }
    }

    @Nested
    @DisplayName("suspension preserves data; reactivation restores")
    class Lifecycle {

        @Test
        @DisplayName("suspend flips status to suspended without removing any data, and audits (Req 13.5, BR9)")
        void suspendPreservesData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Green Meadows", 42);

            fx.service.suspendSociety(id, "non-payment");

            assertThat(fx.isActive(id)).as("society is suspended").isFalse();
            assertThat(fx.dataRows(id)).as("BR9: not one tenant-owned row removed").isEqualTo(42);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_SUSPENDED");
            assertThat(captor.getValue().societyIdOptional()).contains(id);
        }

        @Test
        @DisplayName("reactivate restores active status, preserves data, and audits (Req 13.5)")
        void reactivateRestoresStatus() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.suspendedSociety("Rose Villa", 17);

            fx.service.reactivateSociety(id, "subscription renewed");

            assertThat(fx.isActive(id)).as("society is active again").isTrue();
            assertThat(fx.dataRows(id)).as("data preserved across reactivation").isEqualTo(17);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(fx.audit).record(captor.capture());
            assertThat(captor.getValue().action()).isEqualTo("SOCIETY_REACTIVATED");
            assertThat(captor.getValue().societyIdOptional()).contains(id);
        }

        @Test
        @DisplayName("a suspend/reactivate round-trip leaves every tenant-owned row intact (Req 13.5, BR9)")
        void roundTripPreservesData() {
            PlatformAdminFixture fx = new PlatformAdminFixture();
            UUID id = fx.activeSociety("Palm Court", 100);

            fx.service.suspendSociety(id, "paused");
            assertThat(fx.isActive(id)).isFalse();
            assertThat(fx.dataRows(id)).isEqualTo(100);

            fx.service.reactivateSociety(id, "resumed");
            assertThat(fx.isActive(id)).isTrue();
            assertThat(fx.dataRows(id)).isEqualTo(100);
        }

        @Test
        @DisplayName("a non-platform-admin is denied suspend and reactivate, with no change or audit (Req 3.2)")
        void nonPlatformAdminDenied() {
            PlatformAdminFixture suspendFx = new PlatformAdminFixture().actingAs(MembershipRole.SOCIETY_ADMIN);
            UUID active = suspendFx.activeSociety("Green Meadows", 8);
            assertThatThrownBy(() -> suspendFx.service.suspendSociety(active, "reason"))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(suspendFx.isActive(active)).isTrue();
            assertThat(suspendFx.dataRows(active)).isEqualTo(8);
            verifyNoInteractions(suspendFx.audit);

            PlatformAdminFixture reactivateFx = new PlatformAdminFixture().actingAs(MembershipRole.AUDITOR);
            UUID suspended = reactivateFx.suspendedSociety("Rose Villa", 6);
            assertThatThrownBy(() -> reactivateFx.service.reactivateSociety(suspended, "reason"))
                    .isInstanceOf(AuthorizationException.class);
            assertThat(reactivateFx.isActive(suspended)).isFalse();
            assertThat(reactivateFx.dataRows(suspended)).isEqualTo(6);
            verifyNoInteractions(reactivateFx.audit);
        }
    }
}
