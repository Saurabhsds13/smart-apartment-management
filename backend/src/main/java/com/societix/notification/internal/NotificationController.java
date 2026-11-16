package com.societix.notification.internal;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.notification.api.NotificationService;
import com.societix.notification.api.NotificationView;

/**
 * The signed-in user's notifications (task 18.1; Req 15.2). No endpoint takes a user or society id:
 * both come from the session (Req 1.2, BR1).
 */
@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController {

    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    record UnreadCount(long unread) {
    }

    record MarkedRead(int updated) {
    }

    /** {@code read} filter: omitted = all, {@code false} = unread only, {@code true} = read only. */
    @GetMapping
    PageResponse<NotificationView> list(
            @RequestParam(name = "read", required = false) Boolean read,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listMine(read, page, size);
    }

    @GetMapping("/unread-count")
    UnreadCount unreadCount() {
        return new UnreadCount(service.countMyUnread());
    }

    @PostMapping("/{id}/read")
    NotificationView markRead(@PathVariable UUID id) {
        return service.markRead(id);
    }

    @PostMapping("/read-all")
    MarkedRead markAllRead() {
        return new MarkedRead(service.markAllRead());
    }
}
