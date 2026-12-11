package com.societix.privacy.internal;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import com.societix.privacy.api.ConsentService;
import com.societix.privacy.api.ConsentView;
import com.societix.privacy.api.DataPrincipalRequestService;
import com.societix.privacy.api.DataPrincipalRequestView;
import com.societix.privacy.api.PrivacyNotice;
import com.societix.privacy.api.ProcessingPurpose;
import com.societix.privacy.api.RequestOutcome;
import com.societix.privacy.api.RequestStatus;
import com.societix.privacy.api.RequestType;

/**
 * REST endpoints for the privacy notice, consent, and data-principal requests (task 36.1;
 * Req 18.5-18.7, 25.1-25.3). No endpoint takes a society id; scope comes from the session.
 */
@RestController
@RequestMapping("/api/v1/privacy")
class PrivacyController {

    private final ConsentService consentService;
    private final DataPrincipalRequestService requestService;

    PrivacyController(ConsentService consentService, DataPrincipalRequestService requestService) {
        this.consentService = consentService;
        this.requestService = requestService;
    }

    record ConsentRequest(String noticeVersion) {
    }

    record SubmitRequest(UUID subjectUserId, RequestType type, String details) {
    }

    record ProcessRequest(RequestOutcome outcome, String note) {
    }

    @GetMapping("/notice")
    PrivacyNotice notice() {
        return consentService.notice();
    }

    @GetMapping("/consents")
    List<ConsentView> myConsents() {
        return consentService.listMine();
    }

    @PutMapping("/consents/{purpose}")
    ConsentView record(@PathVariable ProcessingPurpose purpose, @RequestBody ConsentRequest body) {
        return consentService.record(purpose, body.noticeVersion());
    }

    @DeleteMapping("/consents/{purpose}")
    ConsentView withdraw(@PathVariable ProcessingPurpose purpose) {
        return consentService.withdraw(purpose);
    }

    @GetMapping("/members/{userId}/consents")
    List<ConsentView> consentsOf(@PathVariable UUID userId) {
        return consentService.listFor(userId);
    }

    @PostMapping("/requests")
    ResponseEntity<DataPrincipalRequestView> submit(@RequestBody SubmitRequest body) {
        DataPrincipalRequestView created = requestService.submit(body.subjectUserId(), body.type(), body.details());
        return ResponseEntity.created(URI.create("/api/v1/privacy/requests/" + created.id())).body(created);
    }

    @GetMapping("/requests/mine")
    PageResponse<DataPrincipalRequestView> mine(
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return requestService.listMine(page, size);
    }

    @GetMapping("/requests")
    PageResponse<DataPrincipalRequestView> list(
            @RequestParam(name = "status", required = false) RequestStatus status,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return requestService.list(status, page, size);
    }

    @PostMapping("/requests/{id}/process")
    DataPrincipalRequestView process(@PathVariable UUID id, @RequestBody ProcessRequest body) {
        return requestService.process(id, body.outcome(), body.note());
    }
}