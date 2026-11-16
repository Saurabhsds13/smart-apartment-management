package com.societix.reporting.api;

import java.time.LocalDate;
import java.util.Map;

import com.societix.facilitybooking.api.BookingStatus;
import com.societix.maintenance.api.MaintenanceStatus;

/**
 * An operational report for the current Society over an IST date range (task 31.1; Req 14.1, 14.5).
 *
 * <p>Metrics, all scoped to the server-derived Tenant_Context:
 * <ul>
 *   <li>maintenance requests of the Society broken down by lifecycle status (every
 *       {@link MaintenanceStatus} present, zero when none);</li>
 *   <li>visitors whose entry time falls in the range;</li>
 *   <li>bookings whose start time falls in the range, broken down by status (every
 *       {@link BookingStatus} present, zero when none).</li>
 * </ul>
 *
 * <p><strong>Range semantics.</strong> {@code from} and {@code to} are inclusive IST calendar
 * dates; the report covers instants from the start of {@code from} up to and including the end of
 * {@code to} (Asia/Kolkata). <strong>Zero-state (Req 14.5):</strong> an empty tenant yields all-zero
 * counts, never an error.
 *
 * @param from                inclusive start date (IST)
 * @param to                  inclusive end date (IST)
 * @param maintenanceByStatus request count per maintenance status
 * @param visitorCount        number of visitor entries in the range
 * @param bookingsByStatus    booking count per status
 */
public record OperationalReportView(
        LocalDate from,
        LocalDate to,
        Map<MaintenanceStatus, Long> maintenanceByStatus,
        long visitorCount,
        Map<BookingStatus, Long> bookingsByStatus) {

    public OperationalReportView {
        maintenanceByStatus = maintenanceByStatus == null ? Map.of() : Map.copyOf(maintenanceByStatus);
        bookingsByStatus = bookingsByStatus == null ? Map.of() : Map.copyOf(bookingsByStatus);
    }
}
