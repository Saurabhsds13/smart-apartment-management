package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Report-facing aggregate of the current Society's bookings (task 31.1; Req 14.1), consumed by the
 * reporting module for the operational report.
 *
 * <p>Like the other report sources, it performs <em>no</em> permission check of its own (the
 * reporting module authorizes {@code REPORT_GENERATE}) and takes no society parameter — the counts
 * are always the server-derived Tenant_Context's (Req 1.1, 14.1). It runs inside the caller's
 * read-only transaction and arms tenant isolation itself.
 */
public interface BookingReportSource {

    /**
     * Number of bookings of the current Society in each lifecycle status whose start time falls in
     * the half-open window {@code [from, to)}. Every {@link BookingStatus} is present, with
     * {@code 0} for statuses having no bookings (so an empty tenant yields all-zero counts, never
     * an error; Req 14.5).
     *
     * @param from inclusive lower bound on start time
     * @param to   exclusive upper bound on start time
     * @return an unmodifiable map keyed by every {@link BookingStatus}
     */
    Map<BookingStatus, Long> countByStatus(OffsetDateTime from, OffsetDateTime to);
}
