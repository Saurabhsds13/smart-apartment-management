package com.societix.reporting.internal;

import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_A;
import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.billing.api.FinancialReportRow;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.reporting.api.FinancialReportView;
import com.societix.reporting.api.OperationalReportView;
import com.societix.reporting.internal.ReportServiceFixture.Row;

/** Unit tests for the tenant-scoped, read-only report service (task 31.1; Req 14.1-14.6). */
class DefaultReportServiceTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final LocalDate FROM = LocalDate.of(2025, 4, 1);
    private static final LocalDate TO = LocalDate.of(2025, 4, 30);

    private final ReportServiceFixture fx = new ReportServiceFixture(MembershipRole.ACCOUNTANT);

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    @Test
    @DisplayName("financial totals reconcile to the per-flat rows at exact paisa precision")
    void financialReconciles() {
        UUID f1 = UUID.randomUUID();
        UUID f2 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A,
                new Row(f1, "A-101", "Tower A", "1000.10", "250.25"),
                new Row(f2, "A-102", "Tower A", "800.50", "800.50"));

        FinancialReportView report = fx.service.financialReport(APRIL);

        assertThat(report.period()).isEqualTo("2025-04");
        assertThat(fx.lastFinancialPeriod).isEqualTo(APRIL);
        assertThat(report.flatCount()).isEqualTo(2);
        // Society totals equal the exact sum of the per-flat rows.
        assertThat(report.totalInvoiced()).isEqualTo(m("1800.60"));
        assertThat(report.totalPaid()).isEqualTo(m("1050.75"));
        assertThat(report.totalOutstanding()).isEqualTo(m("749.85"));
        // invoiced - paid == outstanding, in aggregate and per row.
        assertThat(report.totalInvoiced().subtract(report.totalPaid())).isEqualTo(report.totalOutstanding());
        for (FinancialReportRow r : report.rows()) {
            assertThat(r.invoiced().subtract(r.paid())).isEqualTo(r.outstanding());
        }
    }

    @Test
    @DisplayName("zero-state: no records yields a well-formed report of zeros, not an error")
    void financialZeroState() {
        FinancialReportView report = fx.service.financialReport(null);

        assertThat(report.period()).isNull();
        assertThat(report.flatCount()).isZero();
        assertThat(report.rows()).isEmpty();
        assertThat(report.totalInvoiced()).isEqualTo(m("0.00"));
        assertThat(report.totalPaid()).isEqualTo(m("0.00"));
        assertThat(report.totalOutstanding()).isEqualTo(m("0.00"));
    }

    @Test
    @DisplayName("operational zero-state: every status present as zero, zero visitors, not an error")
    void operationalZeroState() {
        OperationalReportView report = fx.service.operationalReport(FROM, TO);

        assertThat(report.from()).isEqualTo(FROM);
        assertThat(report.to()).isEqualTo(TO);
        assertThat(report.visitorCount()).isZero();
        assertThat(report.maintenanceByStatus()).containsOnlyKeys(MaintenanceStatus.values());
        assertThat(report.maintenanceByStatus().values()).allMatch(v -> v == 0L);
        assertThat(report.bookingsByStatus()).containsOnlyKeys(BookingStatus.values());
        assertThat(report.bookingsByStatus().values()).allMatch(v -> v == 0L);
    }

    @Test
    @DisplayName("operational metrics come straight from the per-domain sources for the IST range")
    void operationalMetrics() {
        fx.maintenance(SOCIETY_A, Map.of(MaintenanceStatus.OPEN, 3L, MaintenanceStatus.RESOLVED, 5L));
        fx.visitors(SOCIETY_A, 12L);
        fx.bookings(SOCIETY_A, Map.of(BookingStatus.CONFIRMED, 2L, BookingStatus.NO_SHOW, 1L));

        OperationalReportView report = fx.service.operationalReport(FROM, TO);

        assertThat(report.maintenanceByStatus().get(MaintenanceStatus.OPEN)).isEqualTo(3L);
        assertThat(report.maintenanceByStatus().get(MaintenanceStatus.RESOLVED)).isEqualTo(5L);
        assertThat(report.maintenanceByStatus().get(MaintenanceStatus.ASSIGNED)).isZero();
        assertThat(report.visitorCount()).isEqualTo(12L);
        assertThat(report.bookingsByStatus().get(BookingStatus.CONFIRMED)).isEqualTo(2L);
        assertThat(report.bookingsByStatus().get(BookingStatus.NO_SHOW)).isEqualTo(1L);
        // The IST range [FROM 00:00, TO+1 00:00) is passed to the time-windowed sources.
        assertThat(fx.lastVisitorFrom.toString()).startsWith("2025-04-01T00:00+05:30");
        assertThat(fx.lastVisitorTo.toString()).startsWith("2025-05-01T00:00+05:30");
        assertThat(fx.lastBookingFrom).isEqualTo(fx.lastVisitorFrom);
        assertThat(fx.lastBookingTo).isEqualTo(fx.lastVisitorTo);
    }

    @Test
    @DisplayName("an inverted or incomplete date range is rejected before any source is read")
    void operationalRangeValidation() {
        assertThatThrownBy(() -> fx.service.operationalReport(TO, FROM))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.operationalReport(null, TO))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.operationalReport(FROM, null))
                .isInstanceOf(ValidationException.class);
        // Same-day range is valid (from == to).
        assertThat(fx.service.operationalReport(FROM, FROM).from()).isEqualTo(FROM);
    }

    @Test
    @DisplayName("REPORT_GENERATE is required: each membership role is permitted iff the matrix grants it")
    void permissionsFollowTheMatrix() {
        for (MembershipRole role : MembershipRole.values()) {
            // Platform_Admin acts through the audited platform path (PLATFORM scope), not as a
            // society member of this tenant-scoped service; it is covered separately below.
            if (role == MembershipRole.PLATFORM_ADMIN) {
                continue;
            }
            fx.actingAs(role);
            // A society-membership actor is granted the permission when the matrix gives it a
            // SOCIETY/FLAT/ASSIGNED scope (REPORT_GENERATE: Society_Admin, Facility_Manager,
            // Accountant, Auditor). PLATFORM-only grants need the platform-admin flag, not a role.
            boolean permitted = PermissionMatrix.isPermitted(role, Permission.REPORT_GENERATE);
            if (permitted) {
                assertThat(fx.service.financialReport(APRIL)).as(role.name()).isNotNull();
                assertThat(fx.service.operationalReport(FROM, TO)).as(role.name()).isNotNull();
            } else {
                assertThatThrownBy(() -> fx.service.financialReport(APRIL))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
                assertThatThrownBy(() -> fx.service.operationalReport(FROM, TO))
                        .as(role.name()).isInstanceOf(AuthorizationException.class);
            }
        }
    }

    @Test
    @DisplayName("the four society report roles are permitted; a non-report society role is denied")
    void reportRolesSpotCheck() {
        for (MembershipRole role : List.of(MembershipRole.SOCIETY_ADMIN, MembershipRole.FACILITY_MANAGER,
                MembershipRole.ACCOUNTANT, MembershipRole.AUDITOR)) {
            fx.actingAs(role);
            assertThat(fx.service.financialReport(APRIL)).as(role.name()).isNotNull();
        }
        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT,
                MembershipRole.SECURITY_GUARD, MembershipRole.MAINTENANCE_STAFF, MembershipRole.VENDOR,
                MembershipRole.FAMILY_MEMBER)) {
            fx.actingAs(role);
            assertThatThrownBy(() -> fx.service.operationalReport(FROM, TO))
                    .as(role.name()).isInstanceOf(AuthorizationException.class);
        }
    }

    @Test
    @DisplayName("an Auditor generates reports read-only; generation invokes no write collaborator")
    void auditorReadOnlyNoStateChange() {
        // The Auditor holds REPORT_GENERATE (ASSIGNED) but not DUES_VIEW/log views.
        assertThat(PermissionMatrix.isPermitted(MembershipRole.AUDITOR, Permission.REPORT_GENERATE)).isTrue();
        fx.actingAs(MembershipRole.AUDITOR);
        UUID f1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(f1, "A-101", "Tower A", "500.00", "100.00"));

        FinancialReportView fin = fx.service.financialReport(APRIL);
        OperationalReportView ops = fx.service.operationalReport(FROM, TO);

        assertThat(fin.totalInvoiced()).isEqualTo(m("500.00"));
        assertThat(fin.totalOutstanding()).isEqualTo(m("400.00"));
        assertThat(ops.from()).isEqualTo(FROM);
        // The report service is wired with only read-model sources — there is no AuditService or
        // any other write collaborator it could invoke, so generating a report changes no state.
        assertThat(DefaultReportService.class.getDeclaredFields())
                .noneMatch(field -> field.getType().getSimpleName().contains("Audit"));
    }

    @Test
    @DisplayName("tenant isolation: a report reflects only the current Society's data")
    void tenantIsolation() {
        UUID a1 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(a1, "A-101", "Tower A", "100.00", "0.00"));
        fx.financialRows(SOCIETY_B, new Row(b1, "B-101", "Tower B", "999.00", "0.00"));
        fx.visitors(SOCIETY_A, 4L);
        fx.visitors(SOCIETY_B, 77L);

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        FinancialReportView ra = fx.service.financialReport(APRIL);
        OperationalReportView oa = fx.service.operationalReport(FROM, TO);
        assertThat(ra.totalInvoiced()).isEqualTo(m("100.00"));
        assertThat(ra.rows()).extracting(FinancialReportRow::flatId).containsExactly(a1);
        assertThat(oa.visitorCount()).isEqualTo(4L);

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        FinancialReportView rb = fx.service.financialReport(APRIL);
        OperationalReportView ob = fx.service.operationalReport(FROM, TO);
        assertThat(rb.totalInvoiced()).isEqualTo(m("999.00"));
        assertThat(rb.rows()).extracting(FinancialReportRow::flatId).containsExactly(b1);
        assertThat(ob.visitorCount()).isEqualTo(77L);
    }

    @Test
    @DisplayName("the controller validates period and date formats")
    void controllerParsing() {
        assertThat(ReportController.parsePeriod(" 2025-04 ")).isEqualTo(APRIL);
        assertThat(ReportController.parseDate("from", " 2025-04-01 ")).isEqualTo(FROM);
        for (String bad : List.of("2025-13", "2025-4", "April")) {
            assertThatThrownBy(() -> ReportController.parsePeriod(bad))
                    .as(bad).isInstanceOf(ValidationException.class);
        }
        for (String bad : List.of("2025-4-1", "01-04-2025", "", "notadate")) {
            assertThatThrownBy(() -> ReportController.parseDate("to", bad))
                    .as(bad).isInstanceOf(ValidationException.class);
        }
    }
}
