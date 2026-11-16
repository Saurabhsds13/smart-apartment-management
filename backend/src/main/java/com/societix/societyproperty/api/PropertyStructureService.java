package com.societix.societyproperty.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Buildings and flats of the CURRENT Society (task 15.1; Req 4.2-4.8). The Society is always the
 * server-derived Tenant_Context; no method accepts a society id (Req 1.2, BR1). Reads are open to
 * any member of the Society; writes require {@code PROPERTY_STRUCTURE_MANAGE} (Permission Matrix).
 * Ids belonging to another Society behave exactly like ids that do not exist (Req 1.7).
 */
public interface PropertyStructureService {

    PageResponse<BuildingView> listBuildings(String query, int page, int size);

    BuildingView getBuilding(UUID buildingId);

    BuildingView createBuilding(String name, String wing);

    BuildingView updateBuilding(UUID buildingId, String name, String wing);

    /** Rejected while the building still has flats (history preserved). */
    void deleteBuilding(UUID buildingId);

    PageResponse<FlatView> listFlats(UUID buildingId, String query, int page, int size);

    FlatView createFlat(UUID buildingId, String identifier, Integer floor, BigDecimal areaSqFt);

    FlatView updateFlat(UUID flatId, String identifier, Integer floor, BigDecimal areaSqFt);

    /** Rejected while the flat has active resident associations (Req 4.8). */
    void deleteFlat(UUID flatId);

    /** Looks up a flat of the current Society, for other modules' validation. */
    Optional<FlatView> findFlat(UUID flatId);

    /**
     * Every flat of the current Society, ordered by flat id (creation order), for whole-society
     * operations of other modules such as an invoice run (task 23.2).
     *
     * <p>Tenant scoped, but performs <strong>no permission check</strong> of its own: the calling
     * module authorizes its operation first (e.g. {@code INVOICE_GENERATE}) and only then asks for
     * the flat population.
     */
    List<FlatView> listAllFlats();
}
