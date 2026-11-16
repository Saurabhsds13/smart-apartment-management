package com.societix.societyproperty.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatOccupancyCheck;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link PropertyStructureService} (task 15.1; Req 4.2-4.8, 1.4-1.7, 3.2, 3.3, 16.3).
 *
 * <p>Order of operations in every method: arm tenant isolation ({@link TenantDataScope}), resolve
 * the actor and authorize, then touch data. Writes record an audit entry in the same transaction,
 * so the change and its audit record commit together (Req 16.3, 16.6).
 */
@Service
class PropertyStructureServiceImpl implements PropertyStructureService {

    private static final String NOT_FOUND = "The requested resource was not found.";

    private final BuildingRepository buildings;
    private final FlatRepository flats;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectProvider<FlatOccupancyCheck> occupancyChecks;
    private final ObjectMapper objectMapper;

    PropertyStructureServiceImpl(
            BuildingRepository buildings,
            FlatRepository flats,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectProvider<FlatOccupancyCheck> occupancyChecks,
            ObjectMapper objectMapper) {
        this.buildings = buildings;
        this.flats = flats;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.occupancyChecks = occupancyChecks;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ buildings

    @Override
    @Transactional(readOnly = true)
    public PageResponse<BuildingView> listBuildings(String query, int page, int size) {
        UUID societyId = enterRead();
        PageRequest pageable = pageRequest(page, size, Sort.by("name"));
        String q = trimToNull(query);
        Page<Building> result = q == null
                ? buildings.findBySocietyId(societyId, pageable)
                : buildings.findBySocietyIdAndNameContainingIgnoreCase(societyId, q, pageable);
        Map<UUID, Long> counts = flatCounts(societyId, result.getContent());
        List<BuildingView> views = result.getContent().stream()
                .map(b -> toView(b, counts.getOrDefault(b.getId(), 0L)))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public BuildingView getBuilding(UUID buildingId) {
        UUID societyId = enterRead();
        Building b = requireBuilding(societyId, buildingId);
        return toView(b, flats.countBySocietyIdAndBuildingId(societyId, b.getId()));
    }

    @Override
    @Transactional
    public BuildingView createBuilding(String name, String wing) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        String cleanName = requireText("name", name, 100);
        String cleanWing = optionalText("wing", wing, 50);
        if (buildings.existsBySocietyIdAndNameIgnoreCase(societyId, cleanName)) {
            throw duplicateBuilding();
        }
        Building b = new Building(societyId, cleanName, cleanWing);
        saveBuilding(b);
        record(actor, societyId, "BUILDING_CREATED", "Building", b.getId(), null, buildingSummary(b));
        return toView(b, 0);
    }

    @Override
    @Transactional
    public BuildingView updateBuilding(UUID buildingId, String name, String wing) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        Building b = requireBuilding(societyId, buildingId);
        String cleanName = requireText("name", name, 100);
        String cleanWing = optionalText("wing", wing, 50);
        if (buildings.existsBySocietyIdAndNameIgnoreCaseAndIdNot(societyId, cleanName, b.getId())) {
            throw duplicateBuilding();
        }
        Map<String, Object> before = buildingSummary(b);
        b.rename(cleanName, cleanWing);
        saveBuilding(b);
        record(actor, societyId, "BUILDING_UPDATED", "Building", b.getId(), before, buildingSummary(b));
        return toView(b, flats.countBySocietyIdAndBuildingId(societyId, b.getId()));
    }

    @Override
    @Transactional
    public void deleteBuilding(UUID buildingId) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        Building b = requireBuilding(societyId, buildingId);
        if (flats.countBySocietyIdAndBuildingId(societyId, b.getId()) > 0) {
            throw new ConflictException("Remove this building's flats before deleting it.");
        }
        Map<String, Object> before = buildingSummary(b);
        buildings.delete(b);
        record(actor, societyId, "BUILDING_DELETED", "Building", b.getId(), before, null);
    }

    // ------------------------------------------------------------------ flats

    @Override
    @Transactional(readOnly = true)
    public PageResponse<FlatView> listFlats(UUID buildingId, String query, int page, int size) {
        UUID societyId = enterRead();
        Building b = requireBuilding(societyId, buildingId);
        PageRequest pageable = pageRequest(page, size, Sort.by("identifier"));
        String q = trimToNull(query);
        Page<Flat> result = q == null
                ? flats.findBySocietyIdAndBuildingId(societyId, b.getId(), pageable)
                : flats.findBySocietyIdAndBuildingIdAndIdentifierContainingIgnoreCase(societyId, b.getId(), q, pageable);
        List<FlatView> views = result.getContent().stream().map(f -> toView(f, b.getName())).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional
    public FlatView createFlat(UUID buildingId, String identifier, Integer floor, BigDecimal areaSqFt) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        Building b = requireBuilding(societyId, buildingId);
        String cleanId = requireText("identifier", identifier, 50);
        validateFloor(floor);
        BigDecimal area = normalizeArea(areaSqFt);
        if (flats.existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCase(societyId, b.getId(), cleanId)) {
            throw duplicateFlat();
        }
        Flat f = new Flat(societyId, b.getId(), cleanId, floor, area);
        saveFlat(f);
        record(actor, societyId, "FLAT_CREATED", "Flat", f.getId(), null, flatSummary(f));
        return toView(f, b.getName());
    }

    @Override
    @Transactional
    public FlatView updateFlat(UUID flatId, String identifier, Integer floor, BigDecimal areaSqFt) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        Flat f = requireFlat(societyId, flatId);
        String cleanId = requireText("identifier", identifier, 50);
        validateFloor(floor);
        BigDecimal area = normalizeArea(areaSqFt);
        if (flats.existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCaseAndIdNot(
                societyId, f.getBuildingId(), cleanId, f.getId())) {
            throw duplicateFlat();
        }
        Map<String, Object> before = flatSummary(f);
        f.update(cleanId, floor, area);
        saveFlat(f);
        record(actor, societyId, "FLAT_UPDATED", "Flat", f.getId(), before, flatSummary(f));
        String buildingName = buildings.findBySocietyIdAndId(societyId, f.getBuildingId())
                .map(Building::getName).orElse(null);
        return toView(f, buildingName);
    }

    @Override
    @Transactional
    public void deleteFlat(UUID flatId) {
        Actor actor = enterWrite();
        UUID societyId = tenantContext.currentSocietyId();
        Flat f = requireFlat(societyId, flatId);
        boolean occupied = occupancyChecks.orderedStream().anyMatch(c -> c.hasActiveResidents(f.getId()));
        if (occupied) {
            throw new ValidationException("flat", "active-residents",
                    "This flat has active residents. End their occupancy before deleting it.");
        }
        Map<String, Object> before = flatSummary(f);
        flats.delete(f);
        record(actor, societyId, "FLAT_DELETED", "Flat", f.getId(), before, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FlatView> findFlat(UUID flatId) {
        UUID societyId = enterRead();
        return flats.findBySocietyIdAndId(societyId, flatId).map(f -> toView(f,
                buildings.findBySocietyIdAndId(societyId, f.getBuildingId()).map(Building::getName).orElse(null)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<FlatView> listAllFlats() {
        // No permission check by contract: the calling module has already authorized its operation.
        tenantDataScope.activate();
        UUID societyId = tenantContext.currentSocietyId();
        Map<UUID, String> names = new HashMap<>();
        for (Building b : buildings.findAllBySocietyId(societyId)) {
            names.put(b.getId(), b.getName());
        }
        return flats.findAllBySocietyIdOrderByIdAsc(societyId).stream()
                .map(f -> toView(f, names.get(f.getBuildingId())))
                .toList();
    }

    // ------------------------------------------------------------------ helpers

    /** Arms isolation and requires an authenticated member of the current Society. */
    private UUID enterRead() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty()) {
            throw new AuthorizationException();
        }
        return tenantContext.currentSocietyId();
    }

    /** Arms isolation and requires PROPERTY_STRUCTURE_MANAGE (Society_Admin, Facility_Manager). */
    private Actor enterWrite() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PROPERTY_STRUCTURE_MANAGE);
        return actor;
    }

    private Building requireBuilding(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return buildings.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private Flat requireFlat(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return flats.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private void saveBuilding(Building b) {
        try {
            buildings.saveAndFlush(b);
        } catch (DataIntegrityViolationException race) {
            throw duplicateBuilding(); // concurrent create hit the unique index
        }
    }

    private void saveFlat(Flat f) {
        try {
            flats.saveAndFlush(f);
        } catch (DataIntegrityViolationException race) {
            throw duplicateFlat();
        }
    }

    private Map<UUID, Long> flatCounts(UUID societyId, List<Building> page) {
        Map<UUID, Long> counts = new HashMap<>();
        if (page.isEmpty()) {
            return counts;
        }
        for (Object[] row : flats.countByBuilding(societyId, page.stream().map(Building::getId).toList())) {
            counts.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    private static PageRequest pageRequest(int page, int size, Sort sort) {
        return PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size), sort);
    }

    private static String requireText(String field, String value, int max) {
        String v = trimToNull(value);
        if (v == null || v.length() > max) {
            throw new ValidationException(field, "length", "Must be between 1 and " + max + " characters.");
        }
        return v;
    }

    private static String optionalText(String field, String value, int max) {
        String v = trimToNull(value);
        if (v != null && v.length() > max) {
            throw new ValidationException(field, "length", "Must be at most " + max + " characters.");
        }
        return v;
    }

    /** Mirrors ck_flats_floor_range so a bad floor is a field error, not a misreported duplicate. */
    private static Integer validateFloor(Integer floor) {
        if (floor != null && (floor < -5 || floor > 300)) {
            throw new ValidationException("floor", "range", "Floor must be between -5 and 300.");
        }
        return floor;
    }

    private static BigDecimal normalizeArea(BigDecimal area) {
        if (area == null) {
            return null;
        }
        if (area.signum() <= 0) {
            throw new ValidationException("areaSqFt", "positive", "Area must be greater than zero.");
        }
        return area.setScale(2, RoundingMode.HALF_UP);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static ValidationException duplicateBuilding() {
        return new ValidationException("name", "duplicate", "A building with this name already exists.");
    }

    private static ValidationException duplicateFlat() {
        return new ValidationException("identifier", "duplicate",
                "A flat with this number already exists in this building.");
    }

    private static BuildingView toView(Building b, long flatCount) {
        return new BuildingView(b.getId(), b.getName(), b.getWing(), flatCount, b.getCreatedAt());
    }

    private static FlatView toView(Flat f, String buildingName) {
        return new FlatView(f.getId(), f.getBuildingId(), buildingName, f.getIdentifier(), f.getFloor(), f.getAreaSqFt());
    }

    private static Map<String, Object> buildingSummary(Building b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", b.getName());
        m.put("wing", b.getWing());
        return m;
    }

    private static Map<String, Object> flatSummary(Flat f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("buildingId", f.getBuildingId());
        m.put("identifier", f.getIdentifier());
        m.put("floor", f.getFloor());
        m.put("areaSqFt", f.getAreaSqFt());
        return m;
    }

    private void record(Actor actor, UUID societyId, String action, String targetType, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType(targetType)
                .targetId(targetId.toString())
                .beforeSummary(json(before))
                .afterSummary(json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
