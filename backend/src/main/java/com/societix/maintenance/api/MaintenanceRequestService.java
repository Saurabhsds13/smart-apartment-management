package com.societix.maintenance.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Maintenance requests of the CURRENT Society (task 20.1; Req 7.1-7.7). The Society is always the
 * server-derived Tenant_Context; no method accepts a society id. A request of another Society
 * behaves exactly like an id that does not exist (Req 7.7, 1.7).
 *
 * <p>Visibility: Society_Admin / Facility_Manager see every request of the Society; everyone else
 * sees the requests they raised and the requests assigned to them.
 */
public interface MaintenanceRequestService {

    /** Maximum description length (Req 7.2). */
    int MAX_DESCRIPTION = 2000;

    /**
     * Raises a request with status {@link MaintenanceStatus#OPEN} (Req 7.1). Exactly one of
     * {@code flatId} / {@code commonArea} identifies what it is about. A resident may only name a
     * flat they are actively associated with; a Society_Admin / Facility_Manager may name any flat
     * of the Society (Req 7.2).
     *
     * @throws com.societix.common.api.ValidationException on an empty or over-long description,
     *     or a flat the requester may not reference; nothing is created
     */
    MaintenanceRequestView submit(UUID flatId, boolean commonArea, String description);

    /**
     * Assigns (or re-assigns) a request to an active Maintenance_Staff member of the same Society
     * and sets the status to {@link MaintenanceStatus#ASSIGNED} (Req 7.3). Society_Admin /
     * Facility_Manager only.
     *
     * @throws com.societix.authorization.api.AuthorizationException if the assignee is outside the
     *     request's Tenant_Context; the status is unchanged (Req 7.4)
     */
    MaintenanceRequestView assign(UUID requestId, UUID assigneeUserId);

    /**
     * Moves a request to the permitted next status (Req 7.5): ASSIGNED to IN_PROGRESS, IN_PROGRESS
     * to RESOLVED. Maintenance_Staff may update only requests assigned to them. Resolving records
     * the resolution time and notifies the requester in-app (Req 7.6).
     */
    MaintenanceRequestView updateStatus(UUID requestId, MaintenanceStatus status);

    /** Maximum number of attachments per request. */
    int MAX_ATTACHMENTS = 5;

    /**
     * Attaches an uploaded file to a request the caller can view (same visibility rules as
     * {@link #get}; others get not-found). The file must be in the same Society, uploaded by the
     * caller (or the caller is a Society_Admin), and not yet attached elsewhere. At most
     * {@link #MAX_ATTACHMENTS} per request. Returns the updated request.
     *
     * @throws com.societix.common.api.ValidationException if the file is missing, already attached,
     *     already on this request, or the limit is reached
     */
    MaintenanceRequestView addAttachment(UUID requestId, UUID fileId);

    /**
     * Removes an attachment. Allowed for the user who added it and for managers; other viewers get
     * an authorization error, non-viewers not-found. Returns the updated request.
     */
    MaintenanceRequestView removeAttachment(UUID requestId, UUID attachmentId);

    /** Brokered download link for an attachment of a request the caller can view. */
    com.societix.filestorage.api.FileDownloadLink attachmentDownloadLink(UUID requestId, UUID attachmentId);

    /** One request visible to the caller, else not-found (Req 7.7). */
    MaintenanceRequestView get(UUID requestId);

    /** Requests visible to the caller, newest first, optionally filtered by status. */
    PageResponse<MaintenanceRequestView> list(MaintenanceStatus status, int page, int size);
}
