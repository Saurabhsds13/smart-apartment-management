package com.societix.facilitybooking.internal;

import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.facilitybooking.api.BookingReportSource;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.internal.BookingRepository.StatusCount;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link BookingReportSource} (task 31.1; Req 14.1, 14.5).
 *
 * <p>Arms tenant isolation, then counts bookings per status (by start time in {@code [from, to)})
 * in the database for the server-derived Society. Performs no permission check of its own (the
 * reporting module authorizes {@code REPORT_GENERATE}). Every {@link BookingStatus} is present in
 * the result, defaulting to zero, so an empty tenant yields all-zero counts rather than an error.
 */
@Service
class BookingReportSourceImpl implements BookingReportSource {

    private final BookingRepository bookings;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    BookingReportSourceImpl(BookingRepository bookings,
                            TenantDataScope tenantDataScope,
                            TenantContext tenantContext) {
        this.bookings = bookings;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<BookingStatus, Long> countByStatus(OffsetDateTime from, OffsetDateTime to) {
        tenantDataScope.activate();
        UUID societyId = tenantContext.currentSocietyId();
        Map<BookingStatus, Long> counts = new EnumMap<>(BookingStatus.class);
        for (BookingStatus status : BookingStatus.values()) {
            counts.put(status, 0L);
        }
        for (StatusCount row : bookings.countByStatusBetween(societyId, from, to)) {
            counts.put(row.getStatus(), row.getTotal());
        }
        return Map.copyOf(counts);
    }
}
