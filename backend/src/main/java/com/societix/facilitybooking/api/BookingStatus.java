package com.societix.facilitybooking.api;

import java.util.Set;

/**
 * Lifecycle state of a booking (task 29.2; Req 12.2-12.5, 12.9-12.11).
 *
 * <pre>
 *   PENDING   --approve--> CONFIRMED --no-show (after end)--> NO_SHOW
 *   PENDING   --reject---> REJECTED
 *   PENDING | CONFIRMED --cancel (before start)--> CANCELLED
 * </pre>
 * A booking starts CONFIRMED under the {@code auto} approval policy and PENDING under
 * {@code staff_approval}. Only {@link #holdsWindow() window-holding} states take part in conflict
 * prevention, so rejecting or cancelling releases the window (Req 12.5, 12.9).
 */
public enum BookingStatus {
    PENDING,
    CONFIRMED,
    REJECTED,
    CANCELLED,
    NO_SHOW;

    /** States that occupy the facility window (the exclusion constraint's WHERE clause). */
    public static final Set<BookingStatus> HOLDING = Set.of(PENDING, CONFIRMED);

    public boolean holdsWindow() {
        return HOLDING.contains(this);
    }
}
