package com.societix.visitor.internal;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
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
import com.societix.visitor.api.VisitDecision;
import com.societix.visitor.api.VisitorLogFilter;
import com.societix.visitor.api.VisitorRecordView;
import com.societix.visitor.api.VisitorService;
import com.societix.visitor.api.VisitorStatus;

/**
 * REST endpoints for visitor entries, exits, and the visitor log of the signed-in user's Society
 * (task 27.1; Req 10.1-10.6), and residents' visit decisions (task 27.2; Req 11.2-11.4). No endpoint takes a society id or a timestamp to record; scope comes
 * from the session (Req 1.2, BR1) and times from the server clock. Field validation lives in the
 * service so the field-level errors are the same for every caller.
 */
@RestController
@RequestMapping("/api/v1/visitors")
class VisitorController {

    private final VisitorService service;

    VisitorController(VisitorService service) {
        this.service = service;
    }

    /** {@code flatId} is optional: a visit not linked to a flat leaves it null (Req 10.3). */
    record EntryRequest(String visitorName, String contact, UUID flatId) {
    }

    @GetMapping
    PageResponse<VisitorRecordView> log(
            @RequestParam(name = "status", required = false) VisitorStatus status,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(name = "flatId", required = false) UUID flatId,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.log(new VisitorLogFilter(status, from, to, flatId), page, size);
    }

    @GetMapping("/{id}")
    VisitorRecordView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    ResponseEntity<VisitorRecordView> recordEntry(@RequestBody EntryRequest body) {
        VisitorRecordView created = service.recordEntry(body.visitorName(), body.contact(), body.flatId());
        return ResponseEntity.created(URI.create("/api/v1/visitors/" + created.id())).body(created);
    }

    @PostMapping("/{id}/exit")
    VisitorRecordView recordExit(@PathVariable UUID id) {
        return service.recordExit(id);
    }

    /** {@code decision} is APPROVED or DENIED; the decision time is the server's (Req 11.2). */
    record DecisionRequest(VisitDecision decision) {
    }

    /** A resident of the visited flat approves or denies the visit, once (Req 11.2-11.4). */
    @PostMapping("/{id}/decision")
    VisitorRecordView decide(@PathVariable UUID id, @RequestBody DecisionRequest body) {
        return service.decide(id, body == null ? null : body.decision());
    }
}
