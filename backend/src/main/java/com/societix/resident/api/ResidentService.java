package com.societix.resident.api;

import java.util.List;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Owner / tenant / family associations of flats in the CURRENT Society (task 16.1; Req 5.1-5.7,
 * BR8). The Society is always the server-derived Tenant_Context; no method accepts a society id.
 * Flats and associations of another Society behave like ids that do not exist (Req 1.7, 5.4).
 */
public interface ResidentService {

    /**
     * Associates a member of the Society with a flat.
     *
     * <ul>
     *   <li>OWNER / TENANT require {@code RESIDENT_MANAGE} (Society_Admin). A second active tenant
     *       is rejected with a validation error (Req 5.6); an existing owner is kept (Req 5.2).</li>
     *   <li>FAMILY: an Owner/Tenant_Resident ({@code FAMILY_MEMBER_MANAGE}) adds family under their
     *       own active association on that flat, otherwise the request is denied (Req 5.3, 5.7). A
     *       Society_Admin may add family under a given active owner/tenant association.</li>
     * </ul>
     *
     * @param parentAssociationId the owner/tenant association a family member belongs to; ignored
     *     for owners/tenants, optional for a resident adding to their own flat
     */
    ResidentView addResident(UUID flatId, UUID userId, ResidentRelation relation, UUID parentAssociationId);

    /**
     * Ends an active association by stamping its end time; the row is kept as history (Req 5.5,
     * BR8). Ending an owner/tenant also ends the family associations under it.
     */
    ResidentView endAssociation(UUID flatId, UUID associationId);

    /** Residents of one flat, active first; {@code includeEnded} adds the history. */
    List<ResidentView> listFlatResidents(UUID flatId, boolean includeEnded);

    /** Paginated directory of active residents, optionally filtered by name/email. */
    PageResponse<ResidentView> directory(String query, int page, int size);

    /**
     * The signed-in member's own active associations (their flats), so a resident can reach their
     * household without needing the directory permission. Empty when they live in no flat.
     */
    default List<ResidentView> listMine() {
        throw new UnsupportedOperationException("listMine is not supported by this implementation");
    }
}
