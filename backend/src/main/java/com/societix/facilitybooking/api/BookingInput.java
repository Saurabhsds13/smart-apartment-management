package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A booking request (task 29.2; Req 12.2, 12.3, 12.6). Raw caller input, validated by
 * {@link BookingService#request}.
 *
 * @param facilityId the facility to book (of the current Society)
 * @param flatId     the flat the booking is for; a resident must be actively associated with it
 * @param startAt    inclusive start of the window
 * @param endAt      exclusive end of the window
 * @param attendees  number of attendees, 1..facility capacity; {@code null} means 1
 */
public record BookingInput(UUID facilityId, UUID flatId, OffsetDateTime startAt, OffsetDateTime endAt,
                           Integer attendees) {
}
