package com.societix.facilitybooking.api;

import java.time.OffsetDateTime;

/**
 * A window of a facility already held by a pending or confirmed booking (task 29.2). Carries no
 * flat or user reference, so any booking-viewer may see availability without learning who booked.
 *
 * @param startAt inclusive start
 * @param endAt   exclusive end
 * @param pending whether the holding booking still awaits approval
 */
public record TakenInterval(OffsetDateTime startAt, OffsetDateTime endAt, boolean pending) {
}
