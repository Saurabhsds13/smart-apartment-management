package com.societix.facilitybooking.internal;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindowInput;
import com.societix.facilitybooking.api.FacilityInput;
import com.societix.facilitybooking.api.FacilityService;
import com.societix.facilitybooking.api.FacilityView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * REST endpoints for the facilities of the signed-in user's Society (task 29.1; Req 12.1, RD7).
 * No endpoint takes a society id; scope comes from the session (Req 1.2, BR1). There is no delete:
 * a facility is deactivated with {@code PUT} and {@code active = false}. Field validation (name,
 * capacity, bookable window) lives in the service so every caller gets the same field errors.
 */
@RestController
@RequestMapping("/api/v1/facilities")
class FacilityController {

    private final FacilityService service;

    FacilityController(FacilityService service) {
        this.service = service;
    }

    record FacilityRequest(
            String name,
            ApprovalPolicy approvalPolicy,
            Integer capacity,
            BookableWindowInput bookableWindow) {

        FacilityInput toInput() {
            return new FacilityInput(name, approvalPolicy, capacity, bookableWindow);
        }
    }

    record UpdateFacilityRequest(
            String name,
            ApprovalPolicy approvalPolicy,
            Integer capacity,
            BookableWindowInput bookableWindow,
            @NotNull Boolean active) {

        FacilityInput toInput() {
            return new FacilityInput(name, approvalPolicy, capacity, bookableWindow);
        }
    }

    /** {@code q}: optional name fragment; {@code activeOnly}: configurers may hide inactive ones. */
    @GetMapping
    PageResponse<FacilityView> list(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "activeOnly", defaultValue = "false") boolean activeOnly,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.list(q, activeOnly, page, size);
    }

    @GetMapping("/{id}")
    FacilityView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    ResponseEntity<FacilityView> create(@RequestBody FacilityRequest body) {
        FacilityView created = service.create(body.toInput());
        return ResponseEntity.created(URI.create("/api/v1/facilities/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    FacilityView update(@PathVariable UUID id, @Valid @RequestBody UpdateFacilityRequest body) {
        return service.update(id, body.toInput(), body.active());
    }
}
