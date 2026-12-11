package com.societix.maintenance.internal;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.maintenance.api.MaintenanceRequestService;
import com.societix.maintenance.api.MaintenanceRequestView;
import com.societix.maintenance.api.MaintenanceStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * REST endpoints for maintenance requests of the signed-in user's Society (task 20.1; Req 7.1-7.7).
 * No endpoint takes a society id; scope comes from the session (Req 1.2, BR1). Description
 * validation lives in the service so the field-level errors are the same for every caller.
 */
@RestController
@RequestMapping("/api/v1/maintenance-requests")
class MaintenanceRequestController {

    private final MaintenanceRequestService service;

    MaintenanceRequestController(MaintenanceRequestService service) {
        this.service = service;
    }

    /** {@code flatId} names the flat; {@code commonArea = true} (and no flat) means a common area. */
    record SubmitRequest(UUID flatId, boolean commonArea, String description) {
    }

    record AssignRequest(@NotNull UUID assigneeUserId) {
    }

    record AttachmentRequest(@NotNull UUID fileId) {
    }

    record StatusRequest(@NotNull MaintenanceStatus status) {
    }

    @GetMapping
    PageResponse<MaintenanceRequestView> list(
            @RequestParam(name = "status", required = false) MaintenanceStatus status,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.list(status, page, size);
    }

    @GetMapping("/{id}")
    MaintenanceRequestView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    ResponseEntity<MaintenanceRequestView> submit(@RequestBody SubmitRequest body) {
        MaintenanceRequestView created = service.submit(body.flatId(), body.commonArea(), body.description());
        return ResponseEntity.created(URI.create("/api/v1/maintenance-requests/" + created.id())).body(created);
    }

    @PostMapping("/{id}/assign")
    MaintenanceRequestView assign(@PathVariable UUID id, @Valid @RequestBody AssignRequest body) {
        return service.assign(id, body.assigneeUserId());
    }

    @PostMapping("/{id}/attachments")
    MaintenanceRequestView addAttachment(@PathVariable UUID id, @Valid @RequestBody AttachmentRequest body) {
        return service.addAttachment(id, body.fileId());
    }

    @DeleteMapping("/{id}/attachments/{attachmentId}")
    MaintenanceRequestView removeAttachment(@PathVariable UUID id, @PathVariable UUID attachmentId) {
        return service.removeAttachment(id, attachmentId);
    }

    @PostMapping("/{id}/attachments/{attachmentId}/download-link")
    FileDownloadLink attachmentDownloadLink(@PathVariable UUID id, @PathVariable UUID attachmentId) {
        return service.attachmentDownloadLink(id, attachmentId);
    }

    @PostMapping("/{id}/status")
    MaintenanceRequestView updateStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest body) {
        return service.updateStatus(id, body.status());
    }
}
