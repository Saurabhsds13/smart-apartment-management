package com.societix.reporting.api;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Tenant-scoped, read-only report generation for the signed-in user's Society (task 31.1;
 * Req 14.1-14.6).
 *
 * <h2>Authorization</h2>
 * Both methods require {@code REPORT_GENERATE} (Platform_Admin, Society_Admin, Facility_Manager,
 * Accountant, Auditor per the Permission Matrix); any other actor is denied with an
 * {@link com.societix.authorization.api.AuthorizationException} and no report data is returned. An
 * Auditor holds {@code REPORT_GENERATE} and so may generate reports even though it lacks the
 * dues-view/log-view grants — the report reads through dedicated report sources that authorize at
 * the report level, not through the user-facing read models.
 *
 * <h2>Tenant scope (Req 14.1, 14.4)</h2>
 * No method accepts a society identifier: the Society is always the server-derived Tenant_Context,
 * so the report reflects only that Society's data and a request can never reference a Society
 * outside the actor's context (the "out-of-tenant society" case is impossible by construction and
 * is enforced in depth by the tenant filter + RLS on every underlying read).
 *
 * <h2>Read-only (Req 14.3)</h2>
 * Generating a report performs no create/update/delete and writes no audit record — a report read
 * is not a state change — so an Auditor (or anyone) generating a report changes nothing.
 *
 * <h2>Zero-state and failure (Req 14.5, 14.6)</h2>
 * When no qualifying records exist, the report is a well-formed output of zeros/empty rows, never
 * an error. Each report runs in a single read-only transaction; if any underlying source fails,
 * the exception propagates and no partial report is returned as if complete.
 */
public interface ReportService {

    /**
     * Financial/collection report of the current Society for {@code period}, or for all periods
     * when {@code period} is {@code null} (Req 14.1, 14.2, 14.5).
     *
     * @param period the billing period, or {@code null} for all periods
     * @return the report (totals reconcile to invoices/receipts at paisa precision)
     * @throws com.societix.authorization.api.AuthorizationException if the actor lacks
     *         {@code REPORT_GENERATE}
     */
    FinancialReportView financialReport(YearMonth period);

    /**
     * Operational report of the current Society over the inclusive IST date range
     * {@code [from, to]} (Req 14.1, 14.5).
     *
     * @param from inclusive start date (IST)
     * @param to   inclusive end date (IST); must not be before {@code from}
     * @return the operational metrics for the range
     * @throws com.societix.authorization.api.AuthorizationException if the actor lacks
     *         {@code REPORT_GENERATE}
     * @throws com.societix.common.api.ValidationException if {@code to} is before {@code from}
     */
    OperationalReportView operationalReport(LocalDate from, LocalDate to);
}
