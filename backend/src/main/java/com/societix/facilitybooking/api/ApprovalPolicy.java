package com.societix.facilitybooking.api;

import java.util.Locale;

/**
 * How bookings of a facility are confirmed (Req 12.1-12.3, RD7).
 *
 * <ul>
 *   <li>{@link #AUTO}: an eligible booking is confirmed immediately (Req 12.2).</li>
 *   <li>{@link #STAFF_APPROVAL}: a booking starts pending and is confirmed only when a
 *       Facility_Manager or Society_Admin approves it (Req 12.3, 12.4).</li>
 * </ul>
 */
public enum ApprovalPolicy {
    AUTO,
    STAFF_APPROVAL;

    /** @return the database code, e.g. {@code staff_approval} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param code a database code such as {@code auto}
     * @return the matching policy
     * @throws IllegalArgumentException if the code is unknown
     */
    public static ApprovalPolicy fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
