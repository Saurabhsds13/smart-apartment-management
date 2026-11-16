package com.societix.societyproperty.internal;

import java.math.BigDecimal;
import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * REST endpoints for buildings and flats of the signed-in user's Society (task 15.1). No endpoint
 * takes a society id; scope comes from the session (Req 1.2, BR1).
 */
@RestController
@RequestMapping("/api/v1")
class PropertyController {

    private final PropertyStructureService service;

    PropertyController(PropertyStructureService service) {
        this.service = service;
    }

    record BuildingRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 50) String wing) {
    }

    record FlatRequest(
            @NotBlank @Size(max = 50) String identifier,
            @Min(-5) @Max(300) Integer floor,
            @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal areaSqFt) {
    }

    @GetMapping("/buildings")
    PageResponse<BuildingView> listBuildings(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listBuildings(q, page, size);
    }

    @GetMapping("/buildings/{id}")
    BuildingView getBuilding(@PathVariable UUID id) {
        return service.getBuilding(id);
    }

    @PostMapping("/buildings")
    ResponseEntity<BuildingView> createBuilding(@Valid @RequestBody BuildingRequest body) {
        BuildingView created = service.createBuilding(body.name(), body.wing());
        return ResponseEntity.created(URI.create("/api/v1/buildings/" + created.id())).body(created);
    }

    @PutMapping("/buildings/{id}")
    BuildingView updateBuilding(@PathVariable UUID id, @Valid @RequestBody BuildingRequest body) {
        return service.updateBuilding(id, body.name(), body.wing());
    }

    @DeleteMapping("/buildings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteBuilding(@PathVariable UUID id) {
        service.deleteBuilding(id);
    }

    @GetMapping("/buildings/{id}/flats")
    PageResponse<FlatView> listFlats(
            @PathVariable UUID id,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listFlats(id, q, page, size);
    }

    @PostMapping("/buildings/{id}/flats")
    ResponseEntity<FlatView> createFlat(@PathVariable UUID id, @Valid @RequestBody FlatRequest body) {
        FlatView created = service.createFlat(id, body.identifier(), body.floor(), body.areaSqFt());
        return ResponseEntity.created(URI.create("/api/v1/flats/" + created.id())).body(created);
    }

    @PutMapping("/flats/{id}")
    FlatView updateFlat(@PathVariable UUID id, @Valid @RequestBody FlatRequest body) {
        return service.updateFlat(id, body.identifier(), body.floor(), body.areaSqFt());
    }

    @DeleteMapping("/flats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteFlat(@PathVariable UUID id) {
        service.deleteFlat(id);
    }
}
