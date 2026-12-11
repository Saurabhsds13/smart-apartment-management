package com.societix.compliance.internal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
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
import com.societix.compliance.api.BreachRecordView;
import com.societix.compliance.api.BreachService;
import com.societix.compliance.api.ChildDataHandling;
import com.societix.compliance.api.ChildDataService;
import com.societix.compliance.api.ChildDataService.ChildFlag;
import com.societix.compliance.api.GrievanceService;
import com.societix.compliance.api.GrievanceStatus;
import com.societix.compliance.api.GrievanceView;
import com.societix.compliance.api.ProcessorRecordView;
import com.societix.compliance.api.ProcessorService;
import com.societix.compliance.api.TenantTerminationService;
import com.societix.compliance.api.TenantTerminationService.DeletionResult;
import com.societix.compliance.api.TenantTerminationService.TenantDataExport;

/**
 * REST endpoints for the DPDP-readiness capabilities (task 36.2; Req 25.4, 25.6-25.9). Scope comes
 * from the session; authorization and validation live in the services. Termination endpoints are
 * Platform_Admin only. LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
@RestController
@RequestMapping("/api/v1")
class ComplianceController {

    private final GrievanceService grievances;
    private final BreachService breaches;
    private final ProcessorService processors;
    private final ChildDataService children;
    private final TenantTerminationService termination;

    ComplianceController(GrievanceService grievances, BreachService breaches, ProcessorService processors,
                         ChildDataService children, TenantTerminationService termination) {
        this.grievances = grievances;
        this.breaches = breaches;
        this.processors = processors;
        this.children = children;
        this.termination = termination;
    }

    record GrievanceRequest(String details) {
    }

    record GrievanceStatusRequest(GrievanceStatus status, String resolutionNote) {
    }

    record BreachRequest(UUID societyId, OffsetDateTime detectedAt, String summary) {
    }

    record ProcessorRequest(UUID societyId, String vendor, String purpose) {
    }

    record ChildFlagRequest(ChildDataHandling handling) {
    }

    record TerminationRequest(String reason, boolean exportAcknowledged) {
    }

    // --- grievances (Req 25.4)

    @PostMapping("/grievances")
    @ResponseStatus(HttpStatus.CREATED)
    GrievanceView raise(@RequestBody GrievanceRequest body) {
        return grievances.raise(body == null ? null : body.details());
    }

    @GetMapping("/grievances/mine")
    PageResponse<GrievanceView> mine(
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return grievances.mine(page, size);
    }

    @GetMapping("/grievances")
    PageResponse<GrievanceView> list(
            @RequestParam(name = "status", required = false) GrievanceStatus status,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return grievances.list(status, page, size);
    }

    @GetMapping("/grievances/{id}")
    GrievanceView get(@PathVariable UUID id) {
        return grievances.get(id);
    }

    @PostMapping("/grievances/{id}/status")
    GrievanceView updateStatus(@PathVariable UUID id, @RequestBody GrievanceStatusRequest body) {
        return grievances.updateStatus(id, body == null ? null : body.status(),
                body == null ? null : body.resolutionNote());
    }

    // --- breach records (Req 25.6)

    @PostMapping("/compliance/breaches")
    @ResponseStatus(HttpStatus.CREATED)
    BreachRecordView recordBreach(@RequestBody BreachRequest body) {
        return breaches.record(body.societyId(), body.detectedAt(), body.summary());
    }

    @GetMapping("/compliance/breaches")
    List<BreachRecordView> listBreaches() {
        return breaches.list();
    }

    @PostMapping("/compliance/breaches/{id}/notified")
    BreachRecordView markBreachNotified(@PathVariable UUID id) {
        return breaches.markNotified(id);
    }

    // --- processor records (Req 25.7)

    @PostMapping("/compliance/processors")
    @ResponseStatus(HttpStatus.CREATED)
    ProcessorRecordView recordProcessor(@RequestBody ProcessorRequest body) {
        return processors.record(body.societyId(), body.vendor(), body.purpose());
    }

    @GetMapping("/compliance/processors")
    List<ProcessorRecordView> listProcessors() {
        return processors.list();
    }

    // --- children's data (Req 25.8)

    @GetMapping("/compliance/children")
    List<ChildFlag> listChildren() {
        return children.list();
    }

    @PutMapping("/compliance/children/{userId}")
    ChildFlag flagChild(@PathVariable UUID userId, @RequestBody ChildFlagRequest body) {
        return children.flag(userId, body == null ? null : body.handling());
    }

    @DeleteMapping("/compliance/children/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unflagChild(@PathVariable UUID userId) {
        children.unflag(userId);
    }

    // --- tenant termination (Req 25.9), Platform_Admin only

    @PostMapping("/platform/societies/{id}/termination/export")
    TenantDataExport exportSociety(@PathVariable UUID id, @RequestBody TerminationRequest body) {
        return termination.exportSocietyData(id, body == null ? null : body.reason());
    }

    @PostMapping("/platform/societies/{id}/termination/delete")
    DeletionResult deleteSociety(@PathVariable UUID id, @RequestBody TerminationRequest body) {
        return termination.deleteSocietyData(id, body == null ? null : body.reason(),
                body != null && body.exportAcknowledged());
    }
}