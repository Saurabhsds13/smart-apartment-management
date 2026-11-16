package com.societix.maintenance.api;

import java.util.Map;

/**
 * Report-facing aggregate of the current Society's maintenance requests (task 31.1; Req 14.1),
 * consumed by the reporting module for the operational report.
 *
 * <p>Like the billing report source, this is a read-model source and performs <em>no</em>
 * permission check of its own: the reporting module authorizes {@code REPORT_GENERATE} first. There
 * is no society parameter — the counts are always the server-derived Tenant_Context's, so a report
 * can never reference another Society (Req 1.1, 14.1). It runs inside the caller's read-only
 * transaction and arms tenant isolation itself.
 */
public interface MaintenanceReportSource {

    /**
     * Number of maintenance requests of the current Society in each lifecycle status. Every
     * {@link MaintenanceStatus} is present, with {@code 0} for statuses having no requests (so an
     * empty tenant yields all-zero counts, never an error; Req 14.5).
     *
     * @return an unmodifiable map keyed by every {@link MaintenanceStatus}
     */
    Map<MaintenanceStatus, Long> countByStatus();
}
