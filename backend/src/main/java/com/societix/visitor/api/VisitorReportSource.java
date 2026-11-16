package com.societix.visitor.api;

import java.time.OffsetDateTime;

/**
 * Report-facing aggregate of the current Society's visitor records (task 31.1; Req 14.1), consumed
 * by the reporting module for the operational report.
 *
 * <p>Like the other report sources, it performs <em>no</em> permission check of its own (the
 * reporting module authorizes {@code REPORT_GENERATE}) and takes no society parameter — the count
 * is always the server-derived Tenant_Context's (Req 1.1, 14.1). It runs inside the caller's
 * read-only transaction and arms tenant isolation itself.
 */
public interface VisitorReportSource {

    /**
     * Number of visitor records of the current Society whose entry time falls in the half-open
     * window {@code [from, to)}. Returns {@code 0} (never an error) when no record qualifies
     * (Req 14.5).
     *
     * @param from inclusive lower bound on entry time
     * @param to   exclusive upper bound on entry time
     * @return the count of qualifying visitor records
     */
    long countEntriesBetween(OffsetDateTime from, OffsetDateTime to);
}
