package com.societix.facilitybooking.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Facility bookings of the current Society (task 29.2; Req 12.2-12.11, BR5, ADR-5).
 *
 * <p><strong>Permissions</strong> (Permission Matrix): requesting and cancelling require
 * {@code BOOKING_MANAGE} (Society_Admin and Facility_Manager society-wide; Owner and
 * Tenant_Resident for flats they are actively associated with). Approve, reject, and no-show
 * require {@code BOOKING_APPROVE} (Society_Admin, Facility_Manager). Reads require
 * {@code BOOKING_VIEW}: managers see the whole Society, residents see their own flats' bookings
 * and the ones they requested. Bookings, facilities, and flats of another Society are not-found
 * (Req 1.7).
 *
 * <p><strong>Conflicts.</strong> Pending and confirmed bookings hold their window; an overlapping
 * request, a concurrent loser, a transition from a state that does not allow it, and a stale
 * concurrent update all fail with {@link com.societix.common.api.ConflictException} (409) and
 * change nothing. Windows are half-open {@code [start, end)}, so adjacent bookings never conflict.
 *
 * <p>Every state change is audited in the same transaction (Req 16.3); the requester receives an
 * in-app notification when a manager approves or rejects their booking.
 */
public interface BookingService {

    /**
     * Requests a booking: CONFIRMED under the facility's {@code auto} policy (Req 12.2), PENDING
     * under {@code staff_approval} (Req 12.3).
     *
     * @throws com.societix.common.api.NotFoundException   if the facility is missing, inactive, or of another Society
     * @throws com.societix.common.api.ValidationException if the flat, window, or attendees are invalid (Req 12.6)
     * @throws com.societix.common.api.ConflictException   if the window overlaps a pending/confirmed booking (Req 12.7, 12.8)
     */
    BookingView request(BookingInput input);

    /** PENDING -> CONFIRMED, before the booking starts (Req 12.4). */
    BookingView approve(UUID bookingId);

    /** PENDING -> REJECTED, releasing the window (Req 12.5). */
    BookingView reject(UUID bookingId);

    /** PENDING/CONFIRMED -> CANCELLED strictly before the start, releasing the window (Req 12.9, 12.10). */
    BookingView cancel(UUID bookingId);

    /** CONFIRMED -> NO_SHOW once the booking's end time has passed; the record is retained (Req 12.11). */
    BookingView markNoShow(UUID bookingId);

    BookingView get(UUID bookingId);

    /** Bookings visible to the caller, soonest start first. */
    PageResponse<BookingView> list(BookingFilter filter, int page, int size);

    /**
     * Windows of an active facility held by pending or confirmed bookings on the given IST date,
     * ordered by start. Reveals no flat or user.
     */
    List<TakenInterval> availability(UUID facilityId, LocalDate date);
}
