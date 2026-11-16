package com.societix.communication.internal;

import java.net.URI;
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
import com.societix.communication.api.AnnouncementService;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.communication.api.AnnouncementView;

/**
 * REST endpoints for the announcements of the signed-in user's Society (task 19.1; Req 6.1-6.7).
 * No endpoint takes a society id; scope comes from the session (Req 1.2, BR1). Field limits are
 * enforced by the service so a rejection names the offending field consistently (Req 6.2).
 */
@RestController
@RequestMapping("/api/v1/announcements")
class AnnouncementController {

    private final AnnouncementService service;

    AnnouncementController(AnnouncementService service) {
        this.service = service;
    }

    /** {@code targetType} omitted means the whole Society (Req 6.4). */
    record PublishRequest(String title, String body, AnnouncementTargetType targetType, UUID targetId) {
    }

    @GetMapping
    PageResponse<AnnouncementView> list(
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.list(page, size);
    }

    @GetMapping("/{id}")
    AnnouncementView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    ResponseEntity<AnnouncementView> publish(@RequestBody PublishRequest body) {
        AnnouncementView created = service.publish(body.title(), body.body(), body.targetType(), body.targetId());
        return ResponseEntity.created(URI.create("/api/v1/announcements/" + created.id())).body(created);
    }
}
