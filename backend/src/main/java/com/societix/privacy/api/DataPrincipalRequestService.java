package com.societix.privacy.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Access, correction and erasure requests from data principals (task 36.1; Req 18.5, 18.6, 18.7,
 * 25.3). Scope comes from the session. A member may raise a request about themselves; an actor
 * holding the privacy-request handling permission may raise one for any member of the Society, list
 * them, and process them. Every state change writes an audit entry in the same transaction.
 * LEGAL-REVIEW-PENDING: capability only.
 */
public interface DataPrincipalRequestService {

    /**
     * Records a request.
     *
     * @param subjectUserId the data principal; {@code null} means the signed-in member
     * @param details       free text, for a correction the corrected display name (at most 2000 chars)
     * @throws com.societix.authorization.api.AuthorizationException if the actor is not the subject
     *     and may not handle privacy requests; nothing is recorded or removed (Req 18.7)
     * @throws com.societix.common.api.NotFoundException if the subject is not a member of the Society
     * @throws com.societix.common.api.ConflictException if an open request of this type exists
     */
    DataPrincipalRequestView submit(UUID subjectUserId, RequestType type, String details);

    /** @return the signed-in member's own requests, newest first */
    PageResponse<DataPrincipalRequestView> listMine(int page, int size);

    /** @return the Society's requests, newest first, optionally filtered by status; handlers only */
    PageResponse<DataPrincipalRequestView> list(RequestStatus status, int page, int size);

    /**
     * Fulfils or rejects an open request. Fulfilling an access request returns the member's data;
     * a correction replaces the display name with the request's details; an erasure anonymizes the
     * member's personal data while financial and audit records are kept. A handler cannot process
     * a request about their own account.
     *
     * @throws com.societix.authorization.api.AuthorizationException if the actor may not handle
     *     privacy requests; no data is removed or anonymized (Req 18.7)
     * @throws com.societix.common.api.NotFoundException if the request does not exist in the Society
     * @throws com.societix.common.api.ConflictException if the request was already handled
     */
    DataPrincipalRequestView process(UUID requestId, RequestOutcome outcome, String note);
}