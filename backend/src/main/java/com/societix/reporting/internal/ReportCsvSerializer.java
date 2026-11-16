package com.societix.reporting.internal;

import java.math.BigDecimal;
import java.util.List;

import com.societix.billing.api.FinancialReportRow;
import com.societix.common.api.Money;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.reporting.api.FinancialReportView;
import com.societix.reporting.api.OperationalReportView;

/**
 * Serializes report views to CSV (task 31.2; Req 1.9, 14.1).
 *
 * <p>The view it serializes is already scoped to the requester's Tenant_Context by the report
 * service — the CSV carries no society identifier and therefore can only contain the current
 * Society's rows (Req 1.9/14.1). This class performs no authorization and no tenant resolution; it
 * is a pure transformation of an already-authorized, already-scoped view into bytes.
 *
 * <p><strong>Amount format.</strong> Money is emitted as a plain decimal at scale 2 (e.g.
 * {@code 1234.50}), not the display form {@code ₹12,34,567.89}: a machine-readable export must be
 * re-parseable and locale-independent, with no currency symbol or digit grouping. The paisa
 * precision is exact.
 *
 * <p><strong>Zero-state.</strong> A report of zeros yields a header row and (for the financial
 * report) a society-totals row with all-zero amounts; a Society with no flats yields a header and
 * the totals row but no per-flat rows. It is always a well-formed CSV, never an error (Req 14.5).
 */
final class ReportCsvSerializer {

    static final List<String> FINANCIAL_HEADER = List.of(
            "period", "building", "flat", "invoiced", "paid", "outstanding", "invoiceCount");

    private ReportCsvSerializer() {
    }

    /**
     * Financial report as CSV: one row per flat (ordered as the view orders them), then a
     * {@code TOTAL} row carrying the society totals. The period column repeats the report period
     * (or {@code ALL} when the report spans all periods) on every row so each row is self-describing.
     */
    static String financialCsv(FinancialReportView report) {
        String period = report.period() == null ? "ALL" : report.period();
        CsvWriter csv = new CsvWriter();
        csv.writeRow(FINANCIAL_HEADER);
        for (FinancialReportRow row : report.rows()) {
            csv.writeRow(List.of(
                    period,
                    nullToEmpty(row.buildingName()),
                    nullToEmpty(row.flatIdentifier()),
                    amount(row.invoiced()),
                    amount(row.paid()),
                    amount(row.outstanding()),
                    Long.toString(row.invoiceCount())));
        }
        csv.writeRow(List.of(
                period,
                "TOTAL",
                "",
                amount(report.totalInvoiced()),
                amount(report.totalPaid()),
                amount(report.totalOutstanding()),
                Long.toString(report.flatCount())));
        return csv.toCsv();
    }

    static final List<String> OPERATIONAL_HEADER = List.of("from", "to", "metric", "key", "count");

    /**
     * Operational report as CSV: one row per metric. Maintenance and booking breakdowns emit every
     * status (zero when none); the visitor count is a single row. Dates are ISO ({@code YYYY-MM-DD}).
     */
    static String operationalCsv(OperationalReportView report) {
        String from = report.from().toString();
        String to = report.to().toString();
        CsvWriter csv = new CsvWriter();
        csv.writeRow(OPERATIONAL_HEADER);
        for (MaintenanceStatus status : MaintenanceStatus.values()) {
            long count = report.maintenanceByStatus().getOrDefault(status, 0L);
            csv.writeRow(List.of(from, to, "maintenance", status.name(), Long.toString(count)));
        }
        csv.writeRow(List.of(from, to, "visitors", "", Long.toString(report.visitorCount())));
        for (BookingStatus status : BookingStatus.values()) {
            long count = report.bookingsByStatus().getOrDefault(status, 0L);
            csv.writeRow(List.of(from, to, "bookings", status.name(), Long.toString(count)));
        }
        return csv.toCsv();
    }

    /** Plain decimal at scale 2 (one paisa), e.g. {@code 1234.50}; never a currency symbol. */
    private static String amount(BigDecimal value) {
        BigDecimal v = value == null ? Money.ZERO : value;
        return v.setScale(Money.SCALE).toPlainString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
