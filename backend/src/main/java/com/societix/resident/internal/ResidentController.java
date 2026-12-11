package com.societix.resident.internal;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentService;
import com.societix.resident.api.ResidentView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * REST endpoints for flat residents of the signed-in user's Society (task 16.1). No endpoint takes
 * a society id; scope comes from the session (Req 1.2, BR1).
 */
@RestController
@RequestMapping("/api/v1")
class ResidentController {

    private final ResidentService service;

    ResidentController(ResidentService service) {
        this.service = service;
    }

    record ResidentRequest(
            @NotNull UUID userId,
            @NotNull ResidentRelation relation,
            UUID parentAssociationId) {
    }

    @GetMapping("/flats/{flatId}/residents")
    List<ResidentView> listFlatResidents(
            @PathVariable UUID flatId,
            @RequestParam(name = "includeEnded", defaultValue = "false") boolean includeEnded) {
        return service.listFlatResidents(flatId, includeEnded);
    }

    @PostMapping("/flats/{flatId}/residents")
    ResponseEntity<ResidentView> addResident(@PathVariable UUID flatId, @Valid @RequestBody ResidentRequest body) {
        ResidentView created = service.addResident(flatId, body.userId(), body.relation(), body.parentAssociationId());
        return ResponseEntity.created(URI.create("/api/v1/flats/" + flatId + "/residents/" + created.id()))
                .body(created);
    }

    /** Ends an occupancy; the association is kept as history (Req 5.5, BR8). */
    @PostMapping("/flats/{flatId}/residents/{associationId}/end")
    ResidentView endAssociation(@PathVariable UUID flatId, @PathVariable UUID associationId) {
        return service.endAssociation(flatId, associationId);
    }

    /** The signed-in member's own active flats; no permission beyond membership is needed. */
    @GetMapping("/residents/mine")
    List<ResidentView> mine() {
        return service.listMine();
    }

    @GetMapping("/residents")
    PageResponse<ResidentView> directory(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.directory(q, page, size);
    }
}
