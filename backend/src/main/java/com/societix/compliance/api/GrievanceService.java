package com.societix.compliance.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Grievance workflow (task 36.2; Req 25.4). Society scope comes from the session. Any signed-in
 * member of a Society may raise a grievance and list their own; handling (list all, view, change
 * status) requires {@code PRIVACY_REQUEST_HANDLE}. LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
public interface GrievanceService {

    /** Records a new OPEN grievance raised by the current user. */
    GrievanceView raise(String details);

    /** The current user's own grievances, newest first. */
    PageResponse<GrievanceView> mine(int page, int size);

    /** All grievances of the Society, optionally by status (handler only). */
    PageResponse<GrievanceView> list(GrievanceStatus status, int page, int size);

    /** One grievance of the Society (handler only); another Society's id is not-found. */
    GrievanceView get(UUID id);

    /** Moves a grievance to {@code next}, recording the handler and an optional note (handler only). */
    GrievanceView updateStatus(UUID id, GrievanceStatus next, String resolutionNote);
}