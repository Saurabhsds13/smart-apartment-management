package com.societix.facilitybooking.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Facility configuration and browsing for the current Society (task 29.1; Req 12.1, RD7).
 *
 * <p>Configuring (create/update, including deactivation) requires {@code FACILITY_CONFIGURE}
 * (Society_Admin, Facility_Manager). Browsing requires any facility/booking grant
 * ({@code FACILITY_CONFIGURE}, {@code BOOKING_MANAGE}, or {@code BOOKING_VIEW}): residents and
 * auditors see active facilities only; configurers also see inactive ones. Facilities of another
 * Society are not-found (Req 1.7). Writes are audited in the same transaction (Req 16.3).
 */
public interface FacilityService {

    int MAX_NAME = 100;
    int MAX_CAPACITY = 10_000;

    /**
     * Lists facilities sorted by name.
     *
     * @param nameQuery  optional case-insensitive name fragment
     * @param activeOnly restrict to active facilities (always applied for non-configurers)
     */
    PageResponse<FacilityView> list(String nameQuery, boolean activeOnly, int page, int size);

    /** One facility; an inactive one is not-found for non-configurers. */
    FacilityView get(UUID facilityId);

    /** Creates an active facility under the current Society. */
    FacilityView create(FacilityInput input);

    /** Replaces the configuration of a facility and sets its active flag (deactivate/reactivate). */
    FacilityView update(UUID facilityId, FacilityInput input, boolean active);
}
