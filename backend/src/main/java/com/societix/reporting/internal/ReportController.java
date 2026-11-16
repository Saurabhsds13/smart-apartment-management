package com.societix.reporting.internal;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.ValidationException;
import com.societix.reporting.api.FinancialReportView;
import com.societix.reporting.api.OperationalReportView;
import com.societix.reporting.api.ReportService;

/**
 * Tenant-scoped, read-only reports of the signed-in user's Society (tasks 31.1, 31.2; Req 1.9,
 * 14.1-14.6). No parameter names a society; scope comes from the session (Req 1.2, BR1, 14.4). The
 * JSON endpoints (<code>/financial</code>, <code>/operational</code>) and their CSV-export
 * counterparts (<code>/financial.csv</code>, <code>/operational.csv</code>) are all {@code GET}
 * (read-only) and require {@code REPORT_GENERATE}, enforced by the service. A CSV export is the
 * same tenant-scoped view serialized to {@code text/csv}, so it can only contain the current
 * Society's rows (Req 1.9).
 */
@RestController
@RequestMapping("/api/v1/reports")
class ReportController {

    private static final String PERIOD_REGEX = "\\d{4}-(0[1-9]|1[0-2])";
    private static final String DATE_REGEX = "\\d{4}-\\d{2}-\\d{2}";

    private final ReportService service;

    ReportController(ReportService service) {
        this.service = service;
    }

    /**
     * {@code GET /api/v1/reports/financial?period=YYYY-MM}; {@code period} omitted means all
     * periods. (The {@code from}/{@code to} query parameters are accepted for a uniform report URL
     * shape but are not used by the financial report, whose unit of time is the billing period.)
     */
    @GetMapping("/financial")
    FinancialReportView financial(
            @RequestParam(name = "period", required = false) String period,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to) {
        YearMonth p = period == null || period.isBlank() ? null : parsePeriod(period);
        return service.financialReport(p);
    }

    /** {@code GET /api/v1/reports/operational?from=YYYY-MM-DD&to=YYYY-MM-DD} (inclusive IST dates). */
    @GetMapping("/operational")
    OperationalReportView operational(
            @RequestParam(name = "from") String from,
            @RequestParam(name = "to") String to) {
        return service.operationalReport(parseDate("from", from), parseDate("to", to));
    }

    /**
     * {@code GET /api/v1/reports/financial.csv?period=YYYY-MM} — the financial report as a
     * {@code text/csv} attachment (task 31.2; Req 1.9, 14.1). {@code period} omitted means all
     * periods. Scope comes from the session exactly as the JSON endpoint; the CSV carries no society
     * identifier, so it can only contain the current Society's rows. {@code REPORT_GENERATE} is
     * enforced by the service before any data is read. The zero-state is a header + totals CSV,
     * never an error.
     */
    @GetMapping(value = "/financial.csv", produces = "text/csv")
    ResponseEntity<String> financialCsv(
            @RequestParam(name = "period", required = false) String period,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to) {
        YearMonth p = period == null || period.isBlank() ? null : parsePeriod(period);
        FinancialReportView report = service.financialReport(p);
        String filename = "financial-report-" + (p == null ? "all" : p) + ".csv";
        return csvResponse(ReportCsvSerializer.financialCsv(report), filename);
    }

    /**
     * {@code GET /api/v1/reports/operational.csv?from=YYYY-MM-DD&to=YYYY-MM-DD} — the operational
     * report as a {@code text/csv} attachment (task 31.2; Req 1.9, 14.1). Scope and authorization
     * are identical to the JSON endpoint.
     */
    @GetMapping(value = "/operational.csv", produces = "text/csv")
    ResponseEntity<String> operationalCsv(
            @RequestParam(name = "from") String from,
            @RequestParam(name = "to") String to) {
        LocalDate f = parseDate("from", from);
        LocalDate t = parseDate("to", to);
        OperationalReportView report = service.operationalReport(f, t);
        String filename = "operational-report-" + f + "_" + t + ".csv";
        return csvResponse(ReportCsvSerializer.operationalCsv(report), filename);
    }

    /**
     * Wraps CSV text as a UTF-8 {@code text/csv} download attachment. The filename is period/range
     * based and leaks no society identifier.
     */
    private static ResponseEntity<String> csvResponse(String csv, String filename) {
        ContentDisposition disposition = ContentDisposition.attachment().filename(filename).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv);
    }

    static YearMonth parsePeriod(String text) {
        String t = text.strip();
        if (!t.matches(PERIOD_REGEX)) {
            throw new ValidationException("period", "format", "Period must be a month in the form YYYY-MM.");
        }
        try {
            return YearMonth.parse(t);
        } catch (DateTimeParseException e) {
            throw new ValidationException("period", "format", "Period must be a month in the form YYYY-MM.");
        }
    }

    static LocalDate parseDate(String field, String text) {
        if (text == null || text.isBlank()) {
            throw new ValidationException(field, "required", "A date in the form YYYY-MM-DD is required.");
        }
        String t = text.strip();
        if (!t.matches(DATE_REGEX)) {
            throw new ValidationException(field, "format", "Date must be in the form YYYY-MM-DD.");
        }
        try {
            return LocalDate.parse(t);
        } catch (DateTimeParseException e) {
            throw new ValidationException(field, "format", "Date must be in the form YYYY-MM-DD.");
        }
    }
}
