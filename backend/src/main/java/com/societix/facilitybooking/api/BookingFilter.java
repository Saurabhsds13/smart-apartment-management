package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Optional filters of the booking list (task 29.2). Every component may be {@code null}.
 *
 * @param facilityId only bookings of this facility
 * @param flatId     only bookings of this flat (residents: one of their own flats)
 * @param status     only bookings in this state
 * @param from       only bookings ending after this instant (window overlaps {@code [from, to)})
 * @param to         only bookings starting before this instant
 */
public record BookingFilter(UUID facilityId, UUID flatId, BookingStatus status, OffsetDateTime from,
                            OffsetDateTime to) {

    public static BookingFilter none() {
        return new BookingFilter(null, null, null, null, null);
    }
}
