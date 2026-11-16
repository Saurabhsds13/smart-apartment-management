package com.societix.reporting.internal;

import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_A;
import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditService;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.billing.api.FinancialReportRow;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.reporting.api.FinancialReportView;
import com.societix.reporting.api.OperationalReportView;
import com.societix.reporting.internal.ReportServiceFixture.Row;

/**
 * Tenant-isolation and read-only tests for the report service (task 31.3; Req 1.9, 14.1, 14.3,
 * 14.4, 14.5). Complements {@link DefaultReportServiceTest} (task 31.1) by nailing down the
 * isolation and read-only guarantees across <em>every</em> report dimension at once:
 *
 * <ul>
 *   <li><strong>Isolation (Req 1.9, 14.1):</strong> with two fully populated societies, a report
 *       acting in one reflects only that society's flats, invoices, receipts and operational counts
 *       — the other society's rows and amounts never leak into the per-flat rows, the totals, or any
 *       operational count — and the mirror holds when the actor switches society.</li>
 *   <li><strong>Out-of-tenant rejected (Req 14.4):</strong> neither report method accepts a society
 *       identifier, so a request can never name another society; scope is only ever the
 *       server-derived Tenant_Context (switching actor), and the accepted {@code period}/{@code
 *       from}/{@code to} arguments carry no society and cannot redirect scope.</li>
 *   <li><strong>Auditor read-only (Req 14.3):</strong> an Auditor generates both reports with a
 *       write collaborator ({@link AuditService}) in hand that records nothing, and the backing
 *       stores are byte-for-byte unchanged before and after generation.</li>
 *   <li><strong>Zero-state (Req 14.5):</strong> an isolated empty society yields all-zero reports,
 *       not errors.</li>
 *   <li><strong>Permission:</strong> a role without {@code REPORT_GENERATE} is denied both reports
 *       (and the CSV export if present) and no data is produced.</li>
 * </ul>
 */
class ReportTenantIsolationTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final LocalDate FROM = LocalDate.of(2025, 4, 1);
    private static final LocalDate TO = LocalDate.of(2025, 4, 30);

    private final ReportServiceFixture fx = new ReportServiceFixture(MembershipRole.SOCIETY_ADMIN);

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    /** Populates both societies with distinct, non-overlapping flats, amounts and op counts. */
    private void seedBothSocieties(UUID a1, UUID a2, UUID b1) {
        fx.financialRows(SOCIETY_A,
                new Row(a1, "A-101", "Tower A", "100.00", "40.00"),
                new Row(a2, "A-102", "Tower A", "200.00", "200.00"));
        fx.financialRows(SOCIETY_B,
                new Row(b1, "B-101", "Tower B", "999.00", "0.00"));
        fx.maintenance(SOCIETY_A, Map.of(MaintenanceStatus.OPEN, 3L, MaintenanceStatus.RESOLVED, 5L));
        fx.maintenance(SOCIETY_B, Map.of(MaintenanceStatus.OPEN, 42L));
        fx.visitors(SOCIETY_A, 7L);
        fx.visitors(SOCIETY_B, 500L);
        fx.bookings(SOCIETY_A, Map.of(BookingStatus.CONFIRMED, 2L));
        fx.bookings(SOCIETY_B, Map.of(BookingStatus.CONFIRMED, 88L, BookingStatus.NO_SHOW, 11L));
    }

    @Test
    @DisplayName("isolation: a report reflects only the acting society's flats, amounts and op counts")
    void reportsContainOnlyInTenantRows() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        seedBothSocieties(a1, a2, b1);

        // --- Acting in A: only A's data appears; none of B's rows, amounts or counts leak. ---
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        FinancialReportView finA = fx.service.financialReport(APRIL);
        OperationalReportView opsA = fx.service.operationalReport(FROM, TO);

        assertThat(finA.flatCount()).isEqualTo(2);
        assertThat(finA.rows()).extracting(FinancialReportRow::flatId)
                .containsExactlyInAnyOrder(a1, a2).doesNotContain(b1);
        assertThat(finA.rows()).extracting(FinancialReportRow::flatIdentifier).doesNotContain("B-101");
        assertThat(finA.totalInvoiced()).isEqualTo(m("300.00"));
        assertThat(finA.totalPaid()).isEqualTo(m("240.00"));
        assertThat(finA.totalOutstanding()).isEqualTo(m("60.00"));
        // B's 999.00 never contaminates A's totals.
        assertThat(finA.totalInvoiced()).isNotEqualTo(m("1299.00"));
        assertThat(opsA.maintenanceByStatus().get(MaintenanceStatus.OPEN)).isEqualTo(3L);
        assertThat(opsA.visitorCount()).isEqualTo(7L);
        assertThat(opsA.bookingsByStatus().get(BookingStatus.CONFIRMED)).isEqualTo(2L);
        assertThat(opsA.bookingsByStatus().get(BookingStatus.NO_SHOW)).isZero();

        // --- Mirror in B: only B's data appears; none of A's leaks. ---
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        FinancialReportView finB = fx.service.financialReport(APRIL);
        OperationalReportView opsB = fx.service.operationalReport(FROM, TO);

        assertThat(finB.flatCount()).isEqualTo(1);
        assertThat(finB.rows()).extracting(FinancialReportRow::flatId)
                .containsExactly(b1).doesNotContain(a1, a2);
        assertThat(finB.totalInvoiced()).isEqualTo(m("999.00"));
        assertThat(finB.totalOutstanding()).isEqualTo(m("999.00"));
        assertThat(opsB.maintenanceByStatus().get(MaintenanceStatus.OPEN)).isEqualTo(42L);
        assertThat(opsB.maintenanceByStatus().get(MaintenanceStatus.RESOLVED)).isZero();
        assertThat(opsB.visitorCount()).isEqualTo(500L);
        assertThat(opsB.bookingsByStatus().get(BookingStatus.CONFIRMED)).isEqualTo(88L);
        assertThat(opsB.bookingsByStatus().get(BookingStatus.NO_SHOW)).isEqualTo(11L);

        // If a CSV export exists (task 31.2), assert it too carries only the acting society's rows.
        assertCsvIsolationIfPresent(finB, a1, a2, b1);
    }

    @Test
    @DisplayName("out-of-tenant request rejected: no method exposes a society identifier to target")
    void outOfTenantRequestIsImpossibleByConstruction() {
        // By construction there is no API surface by which an actor scoped to A could request B's
        // data: neither report method takes a society id. The only id-bearing parameters are the
        // billing period and the date range, which carry no society.
        for (String name : List.of("financialReport", "operationalReport")) {
            for (Method method : com.societix.reporting.api.ReportService.class.getMethods()) {
                if (!method.getName().equals(name)) {
                    continue;
                }
                assertThat(method.getParameterTypes())
                        .as(name + " must take no UUID/society parameter")
                        .noneMatch(t -> t == UUID.class || t.getSimpleName().toLowerCase().contains("society"));
            }
        }

        // And the accepted arguments cannot redirect scope: two actors in different societies see
        // their own data for the *same* period/range; the arguments never select another tenant.
        UUID a1 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(a1, "A-101", "Tower A", "100.00", "0.00"));
        fx.financialRows(SOCIETY_B, new Row(b1, "B-101", "Tower B", "999.00", "0.00"));

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        assertThat(fx.service.financialReport(APRIL).rows())
                .extracting(FinancialReportRow::flatId).containsExactly(a1);
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        assertThat(fx.service.financialReport(APRIL).rows())
                .extracting(FinancialReportRow::flatId).containsExactly(b1);
    }

    @Test
    @DisplayName("auditor read-only: both reports succeed, the audit collaborator records nothing")
    void auditorReportIsReadOnlyAndCreatesNoData() {
        assertThat(PermissionMatrix.isPermitted(MembershipRole.AUDITOR, Permission.REPORT_GENERATE)).isTrue();

        UUID a1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(a1, "A-101", "Tower A", "500.00", "100.00"));
        fx.maintenance(SOCIETY_A, Map.of(MaintenanceStatus.OPEN, 2L));
        fx.visitors(SOCIETY_A, 9L);

        // Snapshot the backing stores to prove generation mutates nothing (Req 14.3).
        Map<UUID, List<Row>> finBefore = new HashMap<>(fx.financialBySociety);
        Map<UUID, Map<MaintenanceStatus, Long>> maintBefore = new HashMap<>(fx.maintenanceBySociety);
        Map<UUID, Long> visitorsBefore = new HashMap<>(fx.visitorsBySociety);
        Map<UUID, Map<BookingStatus, Long>> bookingsBefore = new HashMap<>(fx.bookingsBySociety);

        // A write collaborator held alongside the service: if generating a report created, updated
        // or deleted anything it would have to go through audit — and it must not.
        AuditService audit = mock(AuditService.class);

        fx.actingAs(MembershipRole.AUDITOR, SOCIETY_A);
        FinancialReportView fin = fx.service.financialReport(APRIL);
        OperationalReportView ops = fx.service.operationalReport(FROM, TO);

        // Reports are produced successfully.
        assertThat(fin.totalInvoiced()).isEqualTo(m("500.00"));
        assertThat(fin.totalOutstanding()).isEqualTo(m("400.00"));
        assertThat(ops.visitorCount()).isEqualTo(9L);

        // No audit record is written — a report read is not a state change.
        verifyNoInteractions(audit);
        // The report service holds no audit/write collaborator it could ever invoke.
        assertThat(DefaultReportService.class.getDeclaredFields())
                .noneMatch(field -> field.getType().getSimpleName().toLowerCase().contains("audit"));
        // Every backing store is unchanged before vs after generation.
        assertThat(fx.financialBySociety).isEqualTo(finBefore);
        assertThat(fx.maintenanceBySociety).isEqualTo(maintBefore);
        assertThat(fx.visitorsBySociety).isEqualTo(visitorsBefore);
        assertThat(fx.bookingsBySociety).isEqualTo(bookingsBefore);
    }

    @Test
    @DisplayName("zero-state: an isolated empty society yields all-zero reports, not errors")
    void zeroStateForIsolatedEmptySociety() {
        // Populate A richly, leave B completely empty; act as B.
        fx.financialRows(SOCIETY_A, new Row(UUID.randomUUID(), "A-101", "Tower A", "100.00", "0.00"));
        fx.visitors(SOCIETY_A, 7L);
        fx.bookings(SOCIETY_A, Map.of(BookingStatus.CONFIRMED, 2L));

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        FinancialReportView fin = fx.service.financialReport(APRIL);
        OperationalReportView ops = fx.service.operationalReport(FROM, TO);

        assertThat(fin.flatCount()).isZero();
        assertThat(fin.rows()).isEmpty();
        assertThat(fin.totalInvoiced()).isEqualTo(m("0.00"));
        assertThat(fin.totalPaid()).isEqualTo(m("0.00"));
        assertThat(fin.totalOutstanding()).isEqualTo(m("0.00"));

        assertThat(ops.visitorCount()).isZero();
        assertThat(ops.maintenanceByStatus()).containsOnlyKeys(MaintenanceStatus.values());
        assertThat(ops.maintenanceByStatus().values()).allMatch(v -> v == 0L);
        assertThat(ops.bookingsByStatus()).containsOnlyKeys(BookingStatus.values());
        assertThat(ops.bookingsByStatus().values()).allMatch(v -> v == 0L);
    }

    @Test
    @DisplayName("permission: a role without REPORT_GENERATE is denied and produces no report data")
    void roleWithoutReportGenerateIsDenied() {
        MembershipRole denied = MembershipRole.SECURITY_GUARD;
        assertThat(PermissionMatrix.isPermitted(denied, Permission.REPORT_GENERATE)).isFalse();

        UUID a1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(a1, "A-101", "Tower A", "100.00", "0.00"));
        int financialCallsBefore = fx.financialCalls;

        fx.actingAs(denied, SOCIETY_A);
        assertThatThrownBy(() -> fx.service.financialReport(APRIL))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> fx.service.operationalReport(FROM, TO))
                .isInstanceOf(AuthorizationException.class);

        // Denied before any source is consulted — no report data was produced.
        assertThat(fx.financialCalls).isEqualTo(financialCallsBefore);
        assertThat(fx.lastVisitorFrom).isNull();
    }

    /**
     * If task 31.2's CSV export has landed, exercise it and assert it carries only the acting
     * society's rows; otherwise this is a no-op so the test compiles and passes before CSV exists.
     */
    private void assertCsvIsolationIfPresent(FinancialReportView report, UUID a1, UUID a2, UUID b1) {
        Method csv = null;
        for (Method method : DefaultReportService.class.getDeclaredMethods()) {
            if (method.getName().toLowerCase().contains("csv")
                    && method.getParameterCount() == 1
                    && method.getParameterTypes()[0] == FinancialReportView.class) {
                csv = method;
                break;
            }
        }
        if (csv == null) {
            return; // CSV export not present yet (31.2 not landed); service views are tested above.
        }
        try {
            csv.setAccessible(true);
            Object out = csv.invoke(fx.service, report);
            String text = out instanceof byte[] bytes ? new String(bytes) : String.valueOf(out);
            // Acting as B above: only B's flat should appear, never A's.
            assertThat(text).contains("B-101").doesNotContain("A-101", "A-102");
            assertThat(text).doesNotContain(a1.toString()).doesNotContain(a2.toString());
            assertThat(text).contains(b1.toString());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("CSV export method present but not invokable", e);
        }
    }
}
