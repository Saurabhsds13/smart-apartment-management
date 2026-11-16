package com.societix.facilitybooking.api;

/**
 * Configuration of a facility as supplied by a Society_Admin or Facility_Manager (Req 12.1, RD7).
 * Validated by the service: name trimmed 1-100 characters and unique per Society
 * (case-insensitive), a policy, a capacity of 1..{@value FacilityService#MAX_CAPACITY}, and a valid
 * {@link BookableWindow}.
 *
 * @param name           display name, e.g. "Clubhouse"
 * @param approvalPolicy auto-confirm or staff approval (RD7)
 * @param capacity       maximum attendees of one booking
 * @param bookableWindow booking rules (daily IST hours, advance limit, durations, slot)
 */
public record FacilityInput(
        String name,
        ApprovalPolicy approvalPolicy,
        Integer capacity,
        BookableWindowInput bookableWindow) {
}
