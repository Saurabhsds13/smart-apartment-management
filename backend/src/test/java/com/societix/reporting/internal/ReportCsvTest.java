package com.societix.reporting.internal;

import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_A;
import static com.societix.reporting.internal.ReportServiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import com.societix.authorization.api.AuthorizationException;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.reporting.internal.ReportServiceFixture.Row;

/**
 * CSV export of the tenant-scoped reports (task 31.2; Req 1.9, 14.1). Exercises the serializer
 * directly and the controller's CSV endpoints over the real authorization service, proving the CSV
 * contains only the current Society's rows, requires {@code REPORT_GENERATE}, and is well-formed in
 * the zero-state.
 */
class ReportCsvTest {

    private static final LocalDate FROM = LocalDate.of(2025, 4, 1);
    private static final LocalDate TO = LocalDate.of(2025, 4, 30);

    private final ReportServiceFixture fx = new ReportServiceFixture(MembershipRole.ACCOUNTANT);
    private final ReportController controller = new ReportController(fx.service);

    private static List<String> lines(String csv) {
        // Split on CRLF, dropping the trailing empty element from the final CRLF.
        return Arrays.stream(csv.split("\r\n", -1)).filter(l -> !l.isEmpty()).toList();
    }

    // ---------------------------------------------------------------- financial CSV

    @Test
    @DisplayName("financial CSV has a header, a per-flat row, and a TOTAL row with exact paisa amounts")
    void financialRowsAndTotals() {
        UUID f1 = UUID.randomUUID();
        UUID f2 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A,
                new Row(f1, "A-101", "Tower A", "1000.10", "250.25"),
                new Row(f2, "A-102", "Tower A", "800.50", "800.50"));

        ResponseEntity<String> response = controller.financialCsv("2025-04", null, null);
        List<String> out = lines(response.getBody());

        assertThat(out.get(0)).isEqualTo("period,building,flat,invoiced,paid,outstanding,invoiceCount");
        // Amounts are plain decimals at paisa precision (no currency symbol, no grouping).
        assertThat(out).contains("2025-04,Tower A,A-101,1000.10,250.25,749.85,1");
        assertThat(out).contains("2025-04,Tower A,A-102,800.50,800.50,0.00,1");
        // TOTAL row carries the society totals and the flat count.
        assertThat(out).contains("2025-04,TOTAL,,1800.60,1050.75,749.85,2");
        assertThat(out).hasSize(4); // header + 2 rows + total
    }

    @Test
    @DisplayName("financial CSV zero-state is a header + all-zero TOTAL row, never an error")
    void financialZeroState() {
        ResponseEntity<String> response = controller.financialCsv(null, null, null);
        List<String> out = lines(response.getBody());

        assertThat(out).hasSize(2); // header + TOTAL only (no flats)
        assertThat(out.get(0)).isEqualTo("period,building,flat,invoiced,paid,outstanding,invoiceCount");
        assertThat(out.get(1)).isEqualTo("ALL,TOTAL,,0.00,0.00,0.00,0");
    }

    @Test
    @DisplayName("tenant isolation: the financial CSV never contains another Society's flats or amounts")
    void financialTenantIsolation() {
        UUID a1 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(a1, "A-101", "Tower A", "100.00", "0.00"));
        fx.financialRows(SOCIETY_B, new Row(b1, "B-101", "Tower B", "999.00", "0.00"));

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        String csvA = controller.financialCsv("2025-04", null, null).getBody();
        assertThat(csvA).contains("A-101").contains("Tower A").contains("100.00");
        assertThat(csvA).doesNotContain("B-101").doesNotContain("Tower B").doesNotContain("999.00");

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        String csvB = controller.financialCsv("2025-04", null, null).getBody();
        assertThat(csvB).contains("B-101").contains("Tower B").contains("999.00");
        assertThat(csvB).doesNotContain("A-101").doesNotContain("Tower A");
    }

    @Test
    @DisplayName("fields containing commas or quotes are RFC-4180 escaped in the financial CSV")
    void financialEscaping() {
        UUID f1 = UUID.randomUUID();
        fx.financialRows(SOCIETY_A, new Row(f1, "A-101", "Tower A, East \"Wing\"", "10.00", "0.00"));

        String csv = controller.financialCsv("2025-04", null, null).getBody();

        assertThat(csv).contains("\"Tower A, East \"\"Wing\"\"\"");
    }

    // ---------------------------------------------------------------- operational CSV

    @Test
    @DisplayName("operational CSV lists every status plus the visitor count for the range")
    void operationalMetrics() {
        fx.maintenance(SOCIETY_A, Map.of(MaintenanceStatus.OPEN, 3L, MaintenanceStatus.RESOLVED, 5L));
        fx.visitors(SOCIETY_A, 12L);
        fx.bookings(SOCIETY_A, Map.of(BookingStatus.CONFIRMED, 2L, BookingStatus.NO_SHOW, 1L));

        ResponseEntity<String> response = controller.operationalCsv("2025-04-01", "2025-04-30");
        List<String> out = lines(response.getBody());

        assertThat(out.get(0)).isEqualTo("from,to,metric,key,count");
        assertThat(out).contains("2025-04-01,2025-04-30,maintenance,OPEN,3");
        assertThat(out).contains("2025-04-01,2025-04-30,maintenance,RESOLVED,5");
        assertThat(out).contains("2025-04-01,2025-04-30,maintenance,ASSIGNED,0");
        assertThat(out).contains("2025-04-01,2025-04-30,visitors,,12");
        assertThat(out).contains("2025-04-01,2025-04-30,bookings,CONFIRMED,2");
        assertThat(out).contains("2025-04-01,2025-04-30,bookings,NO_SHOW,1");
        // header + 4 maintenance statuses + visitors + 5 booking statuses
        assertThat(out).hasSize(1 + MaintenanceStatus.values().length + 1 + BookingStatus.values().length);
    }

    @Test
    @DisplayName("operational CSV zero-state yields a header + every status at zero")
    void operationalZeroState() {
        List<String> out = lines(controller.operationalCsv("2025-04-01", "2025-04-30").getBody());

        assertThat(out.get(0)).isEqualTo("from,to,metric,key,count");
        assertThat(out).contains("2025-04-01,2025-04-30,visitors,,0");
        for (MaintenanceStatus s : MaintenanceStatus.values()) {
            assertThat(out).contains("2025-04-01,2025-04-30,maintenance," + s.name() + ",0");
        }
        for (BookingStatus s : BookingStatus.values()) {
            assertThat(out).contains("2025-04-01,2025-04-30,bookings," + s.name() + ",0");
        }
    }

    @Test
    @DisplayName("operational tenant isolation: the CSV reflects only the current Society's visitor count")
    void operationalTenantIsolation() {
        fx.visitors(SOCIETY_A, 4L);
        fx.visitors(SOCIETY_B, 77L);

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        assertThat(controller.operationalCsv("2025-04-01", "2025-04-30").getBody())
                .contains("visitors,,4").doesNotContain("visitors,,77");

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        assertThat(controller.operationalCsv("2025-04-01", "2025-04-30").getBody())
                .contains("visitors,,77").doesNotContain("visitors,,4");
    }

    // ---------------------------------------------------------------- headers + authorization

    @Test
    @DisplayName("CSV responses are text/csv attachments whose filename leaks no society identifier")
    void csvResponseHeaders() {
        ResponseEntity<String> fin = controller.financialCsv("2025-04", null, null);
        assertThat(fin.getHeaders().getContentType().toString()).startsWith("text/csv");
        String disposition = fin.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertThat(disposition).contains("attachment").contains("financial-report-2025-04.csv");

        ResponseEntity<String> ops = controller.operationalCsv("2025-04-01", "2025-04-30");
        String opsDisposition = ops.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertThat(opsDisposition).contains("operational-report-2025-04-01_2025-04-30.csv");
        // The all-periods financial export names the period "all", not a society id.
        assertThat(controller.financialCsv(null, null, null).getHeaders()
                .getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("financial-report-all.csv");

        assertThat(MediaType.valueOf("text/csv")).isNotNull();
    }

    @Test
    @DisplayName("REPORT_GENERATE is required: a denied role gets no CSV (403-mapped AuthorizationException)")
    void deniedRoleGetsNoCsv() {
        fx.actingAs(MembershipRole.OWNER); // Owner lacks REPORT_GENERATE
        assertThatThrownBy(() -> controller.financialCsv("2025-04", null, null))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> controller.operationalCsv("2025-04-01", "2025-04-30"))
                .isInstanceOf(AuthorizationException.class);
    }
}
